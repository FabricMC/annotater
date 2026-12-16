import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");

const lint = (comments) => spawnSync(process.execPath, ["markdownlint.ts"], {
  cwd: root,
  input: JSON.stringify(comments),
  encoding: "utf8",
  // Report to stderr instead of as GitHub Actions annotations.
  env: { ...process.env, GITHUB_ACTIONS: "" },
});

const assertValid = (comments) => {
  const { status, stderr } = lint(comments);
  assert.equal(status, 0, `Linting failed:\n${stderr}`);
};

const assertInlineHtml = (comments, elements) => {
  const { status, stderr } = lint(comments);
  assert.equal(status, 1, "Linting should fail");
  const reported = [...stderr.matchAll(/\[MD033\/no-inline-html\].*Inline HTML Element: ([\w$]+)/g)]
    .map((match) => match[1]);
  assert.deepEqual(reported.sort(), [...elements].sort());
};

test("accepts type parameter tags", () => {
  assertValid({
    "net/minecraft/example/TypeParameter": "A codec.\n\n@param <B> the type of the buffer\n@param <V> the value to be encoded/decoded",
  });
});

test("accepts regular parameter tags next to type parameter tags", () => {
  assertValid({
    "net/minecraft/example/Parameters": "Creates a stream codec.\n\n@param <T> the type of the value\n@param value the value to encode\n@param codec the codec for `value`\n@return the new codec\n@throws java.lang.IllegalArgumentException if `value` is invalid",
  });
});

test("accepts type parameter tags with unusual whitespace", () => {
  assertValid({
    "net/minecraft/example/Whitespace": "A generic class.\n\n  @param <T>   the type parameter\n@param  <U> the other type parameter\n@param<T> the type parameter without a space",
  });
});

test("accepts type parameter tags with references in their description", () => {
  assertValid({
    "net/minecraft/example/Links": "A codec.\n\n@param <B> the type of the buffer, typically [io.netty.buffer.ByteBuf] or [net.minecraft.network.FriendlyByteBuf]",
  });
});

test("still accepts HTML-like text in code spans", () => {
  assertValid({
    "net/minecraft/example/Code": "Returns a `StreamCodec<B, V>` for the given `value`.\n\n@param <T> the type of the value\n@param value the value, for example `new Foo<T>()`",
  });
});

test("still rejects inline HTML", () => {
  assertInlineHtml({
    "net/minecraft/example/Html": "Returns an <b>important</b> value.",
  }, ["b"]);
});

test("still rejects type-parameter-like HTML outside @param tags", () => {
  assertInlineHtml({
    "net/minecraft/example/Prose": "Returns a <T> value.",
    "net/minecraft/example/ParamDescription": "@param value a value of type <T>",
  }, ["T", "T"]);
});

test("only allows the type parameter tag, not other HTML on the same line", () => {
  assertInlineHtml({
    "net/minecraft/example/Mixed": "@param <T> the value, rendered using <b>bold</b>\n@param <V> the value type",
  }, ["b"]);
});

test("does not allow HTML in other block tags", () => {
  assertInlineHtml({
    "net/minecraft/example/Throws": "@throws java.lang.IllegalArgumentException when <b>broken</b>",
  }, ["b"]);
});

test("only allows @param tags at the start of a line", () => {
  assertInlineHtml({
    "net/minecraft/example/Inline": "Document types using @param <T>.\n\n> @param <T> the type\n\n- @param <T> the type",
  }, ["T", "T", "T"]);
});

test("still reports other lint errors alongside allowed type parameter tags", () => {
  const { status, stderr } = lint({
    "net/minecraft/example/Reference": "@param <T> the type\n\nSee [Other] for details.",
  });
  assert.equal(status, 1, "Linting should fail");
  assert.match(stderr, /\[JD001\/javadoc-references\]/);
  assert.doesNotMatch(stderr, /MD033/);
});
