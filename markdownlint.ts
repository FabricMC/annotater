import * as github from "@actions/core";
import type { Configuration, MicromarkToken, Rule } from "markdownlint";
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
const TYPE_PARAM_TAG = /^([ \t]*@param[ \t]+)<([$_A-Za-z][$_A-Za-z0-9]*)>/gm;

const findTokens = (tokens: MicromarkToken[], ...types: string[]): MicromarkToken[] =>
  tokens.flatMap((t) => [
    ...(types.includes(t.type) ? [t] : []),
    ...findTokens(t.children, ...types),
  ]);

// Sanitize the input string before passing it to markdownlint
const strings = Object.fromEntries(
  Object.entries((await consumers.json(process.stdin)) as Record<string, string>).map(([name, text]) => [
    name,
    text.replace(TYPE_PARAM_TAG, (_, prefix: string, param: string) => `${prefix} ${param} `),
  ]),
);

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

const results = await markdownlint.lint({
  strings, 
  frontMatter: null,
  config,
  customRules,
});

let errorCount = 0;
for (const [name, errors] of Object.entries(results)) {
  const file = `mappings/${name.split(".")[0]!.split("$")[0]!}.mapping`;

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
