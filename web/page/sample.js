// What `samples.js` and the test know about the samples in the documentation.

/** Whether a block is a file that the sample after it imports. */
export const isFile = (title) => /.+\/.+\.jez/.test(title);

/** A page has no files, network, processes or databases, and only the packages that are a part of jez. */
const NEEDS_COMPUTER = /^import (?!jez\.)|^import jez\.(http|net|process|sql|telemetry)\b|\b(File|Folder|Path|Process)[.(]|\bLogger\.file\b|\.file\(|\b(read|write)(Csv|Jsonl|Parquet)\b/m;

export const canRun = (code, title) => !isFile(title) && !/Doesn't run yet|^Needs /.test(title) && !/^@test/m.test(code) && !NEEDS_COMPUTER.test(code);

/** Many samples are only the inside of a program. */
export function wholeProgram(code) {
  if (/^fn main\(/m.test(code)) return code;
  // Texts over several lines would change with their indentation.
  const inside = code.includes('"""') ? code : code.replaceAll(/^(?=.)/gm, '  ');
  return `fn main(): Unit = {\n${inside.trimEnd()}\n}\n`;
}
