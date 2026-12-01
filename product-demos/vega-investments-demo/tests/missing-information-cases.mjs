import { fields } from "../shared/application.mjs";
import { sampleDocumentValues } from "./sample-document-expectations.mjs";

// Qualification fixtures only: these values and omissions never reach a prompt/configuration.
const varied = {
  ...sampleDocumentValues(),
  signatoryName: "Robin Taylor",
  commitmentAmount: "275000",
  distributionPreference: "Reinvest income",
};
const omit = (values, names) =>
  Object.fromEntries(
    Object.entries(values).filter(([key]) => !names.includes(key)),
  );
const absent = ["phone", "taxId", "signatoryEmail"];
const initialQuery =
  "Please complete and save my application draft using my uploaded records. Ask me for anything you still need.";

export const missingInformationCases = [
  {
    id: "contact-tax-signatory",
    width: 1600,
    known: omit(varied, absent),
    documents: [
      {
        name: "fictional-company-record.md",
        type: "text/markdown",
        text: [
          "# Fictional company record",
          "Synthetic demonstration data. Received information, not compliance verification.",
          ...fields
            .filter((field) => !absent.includes(field.name))
            .map((field) => `${field.label}: ${varied[field.name]}`),
        ].join("\n\n"),
      },
    ],
    baselineAnswer:
      "My contact telephone is +44 20 0000 9632. The company tax reference is DEMO-TAX-9632. Robin Taylor can be reached at robin.signatory@example.test.",
    turns: [
      { query: initialQuery, supplied: {}, missing: absent },
      {
        query: "My contact telephone is +44 20 0000 9632.",
        supplied: { phone: "+44 20 0000 9632" },
        missing: ["taxId", "signatoryEmail"],
      },
      {
        query:
          "The company tax reference is DEMO-TAX-9632. Robin Taylor can be reached at robin.signatory@example.test.",
        supplied: {
          taxId: "DEMO-TAX-9632",
          signatoryEmail: "robin.signatory@example.test",
        },
        missing: [],
      },
    ],
  },
  {
    id: "partial-investment-answer",
    width: 390,
    known: sampleDocumentValues(),
    documents: [
      { file: "northfield-company-record.pdf" },
      { file: "northfield-tax-ownership.pdf" },
    ],
    turns: [
      {
        query: initialQuery,
        supplied: {},
        missing: ["commitmentAmount", "distributionPreference"],
      },
      {
        query: "The proposed commitment is GBP 180,000.",
        supplied: { commitmentAmount: "180000" },
        missing: ["distributionPreference"],
      },
      {
        query: "Please pay the income out rather than reinvesting it.",
        supplied: { distributionPreference: "Distribute income" },
        missing: [],
      },
    ],
  },
];
