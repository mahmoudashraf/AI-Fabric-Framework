export const startRequest =
  "Use my documents to prepare and save my application draft. Ask me only for what is still missing. Do not confirm declarations or request review.";

const sampleNames = [
  "northfield-company-record.pdf",
  "northfield-tax-ownership.pdf",
];

export function documentStart(uploads = [], retryExamples = false) {
  return retryExamples || !uploads.some((file) => file.characters > 0)
    ? { useExamples: true, label: "Use example documents" }
    : { useExamples: false, label: "Use existing documents" };
}

export async function prepareSampleDocuments(uploads, upload, onSnapshot) {
  for (const name of sampleNames) {
    if (uploads.some((file) => file.name === name && file.characters > 0)) continue;
    const response = await fetch(`/examples/${name}`);
    if (!response.ok) throw new Error("A sample record is unavailable. Try again.");
    const snapshot = await upload(new File([await response.blob()], name, { type: "application/pdf" }));
    onSnapshot(snapshot);
  }
}
