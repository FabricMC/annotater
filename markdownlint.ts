import * as github from "@actions/core";
import type { Configuration, LintError, MicromarkToken, Rule } from "markdownlint";
import * as markdownlint from "markdownlint/promise";
import * as process from "node:process";
import * as consumers from "node:stream/consumers";

const config: Configuration = {
  "default": true,

  "code-block-style": { style: "fenced" },
  "code-fence-style": { style: "backtick" },
  "emphasis-style": { style: "underscore" },
  "first-line-heading": false,
  "heading-style": { style: "atx" },
  "line-length": false,
  "no-trailing-spaces": { br_spaces: 0 },
  "ol-prefix": { style: "ordered" },
  "reference-links-images": false,
  "single-trailing-newline": false,
  "strong-style": { style: "asterisk" },
  "ul-style": { style: "dash" },
};

const REFERENCE = /^(?:(?![0-9])[\w$]+(?:[.](?![0-9])[\w$]+)*)?(?:#(?![0-9])[\w$]+(?:\(.*\))?)?$/;
const QUALIFIED_NAME = /^(?:[a-z_][\w$]*\.)+[A-Z_$][\w$]*(?:\.[A-Z_$][\w$]*)*$/;
const TAG_WITH_REFERENCE = /^\s*@(?:see|throws)\s+([^\s(]+(?:\([^)]*\))?)/;
const TYPE_PARAM_TAG = /^(\s*@param\s*)(<[A-Za-z_$][\w$]*>)/;

// Javadocs document type parameters with a tag like `@param <T>`, where `<T>` is not HTML.
// The inline HTML rule only needs to be suppressed for that one tag, not for the whole line.
const isTypeParamTag = (comment: string, error: LintError): boolean => {
  if (!error.ruleNames.includes("MD033") || !error.errorRange) {
    return false;
  }

  const line = comment.split(/\r\n?|\n/)[error.lineNumber - 1] ?? "";
  const match = TYPE_PARAM_TAG.exec(line);
  const [startColumn, length] = error.errorRange;

  return match !== null
    && startColumn === match[1]!.length + 1
    && length === match[2]!.length;
};

const findTokens = (tokens: MicromarkToken[], ...types: string[]): MicromarkToken[] =>
  tokens.flatMap((t) => [
    ...(types.includes(t.type) ? [t] : []),
    ...findTokens(t.children, ...types),
  ]);

const customRules: Rule[] = [
  {
    names: ["JD001", "javadoc-references"],
    description: "References to Java symbols.",
    tags: ["javadoc"],
    parser: "micromark",
    function({ name, parsers }, onError) {
      const className = name.split(".")[0]!.replaceAll(/[/$]/g, ".");

      const getProblemDetails = (reference: string): string | undefined => {
        if (!reference || !REFERENCE.test(reference)) {
          return;
        }

        const indexOfHash = reference.indexOf("#");
        const target = reference.replace(/#.*?$/, "");

        if (indexOfHash > 0 && target === className) {
          return `Use "${reference.slice(indexOfHash)}" for a member of the same class`;
        }

        if (target && !QUALIFIED_NAME.test(target)) {
          return `Use the fully-qualified name of "${target}"`;
        }

        return;
      };

      // link-like references
      for (const token of findTokens(parsers.micromark.tokens, "undefinedReference")) {
        const reference = token.text.replaceAll(/^\[|\]$/g, "");
        const detail = REFERENCE.test(reference)
          ? getProblemDetails(reference)
          : `"${reference}" is not a valid Java symbol, escape the brackets if needed`;
        if (detail) {
          onError({
            lineNumber: token.startLine,
            detail,
            context: reference,
            range: [token.startColumn + 1, reference.length],
          });
        }
      }

      // tags that take a reference, such as @see
      for (const token of findTokens(parsers.micromark.tokens, "paragraph")) {
        const lines = token.text.split("\n");
        for (let i = 0; i < lines.length; i++) {
          const text = lines[i]!;
          const reference = TAG_WITH_REFERENCE.exec(text)?.[1] || "";
          const detail = getProblemDetails(reference);
          if (detail) {
            onError({
              lineNumber: token.startLine + i,
              detail,
              context: reference,
              range: [text.indexOf(reference) + 1, reference.length],
            });
          }
        }
      }
    },
  },
];

const comments = (await consumers.json(process.stdin)) as Record<string, string>;
const results = await markdownlint.lint({
  strings: comments,
  frontMatter: null,
  config,
  customRules,
});

let errorCount = 0;
for (const [name, allErrors] of Object.entries(results)) {
  const file = `mappings/${name.split(".")[0]!.split("$")[0]!}.mapping`;
  const errors = allErrors.filter((e) => !isTypeParamTag(comments[name] ?? "", e));

  for (const e of errors) {
    const title = e.ruleNames.join("/");
    const message = [`${name}:${e.lineNumber}:`, e.ruleDescription, e.errorDetail].join(" ");

    if (process.env["GITHUB_ACTIONS"]) {
      github.error(message, { file, title });
    } else {
      console.error(`${file}: [${title}] ${message}`);
    }
  }

  errorCount += errors.length;
}

if (errorCount > 0) {
  process.exit(1);
}
