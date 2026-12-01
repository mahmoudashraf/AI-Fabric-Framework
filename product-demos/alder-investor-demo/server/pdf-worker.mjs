import { parentPort, workerData } from "node:worker_threads";
import { PDFParse } from "pdf-parse";

const parser = new PDFParse({
  data: new Uint8Array(workerData.data),
  isEvalSupported: false,
  disableFontFace: true,
});
try {
  const info = await parser.getInfo();
  if (info.total > 20)
    throw new Error("Use a PDF with no more than 20 pages for this demo.");
  const result = await parser.getText();
  parentPort.postMessage({ text: result.text, pages: info.total });
} catch {
  parentPort.postMessage({
    error:
      "This PDF could not be read within the demo limits (20 pages, unencrypted text). Try a text PDF or TXT file.",
  });
} finally {
  await parser.destroy();
}
