import { Worker } from "node:worker_threads";

export const MAX_DOCUMENT_TEXT = 30000;
export async function extractDocument(data, type) {
  let result;
  if (type === "application/pdf") {
    result = await new Promise((resolve, reject) => {
      const worker = new Worker(new URL("./pdf-worker.mjs", import.meta.url), {
        workerData: { data },
        resourceLimits: {
          maxOldGenerationSizeMb: 80,
          maxYoungGenerationSizeMb: 16,
        },
      });
      let settled = false;
      const finish = (error, value) => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        void worker.terminate();
        error ? reject(error) : resolve(value);
      };
      const timer = setTimeout(
        () =>
          finish(
            new Error(
              "PDF processing timed out. Try a smaller text PDF or TXT file.",
            ),
          ),
        10000,
      );
      worker.once("message", (value) =>
        value.error ? finish(new Error(value.error)) : finish(null, value),
      );
      worker.once("error", () =>
        finish(
          new Error(
            "The PDF could not be read. Try a smaller, unencrypted text PDF or TXT file.",
          ),
        ),
      );
      worker.once("exit", (code) => {
        if (!settled)
          finish(
            new Error(
              `PDF processing stopped (${code}). Try a text PDF or TXT file.`,
            ),
          );
      });
    }).catch((error) => {
      throw Object.assign(error, { status: 422 });
    });
  } else {
    try {
      result = {
        text: new TextDecoder("utf-8", { fatal: true }).decode(data),
        pages: null,
      };
    } catch {
      throw Object.assign(new Error("Use a UTF-8 text or Markdown file."), {
        status: 422,
      });
    }
  }
  const text = result.text.replace(/\0/g, "").trim();
  if (text.length < 10)
    throw Object.assign(
      new Error(
        "No readable text found. Upload a text PDF, TXT or Markdown document; scanned PDFs need OCR first.",
      ),
      { status: 422 },
    );
  if (text.length > MAX_DOCUMENT_TEXT)
    throw Object.assign(
      new Error(
        "This document exceeds the 30,000-character demo limit. Upload a shorter extract.",
      ),
      { status: 413 },
    );
  return { text, pages: result.pages };
}
