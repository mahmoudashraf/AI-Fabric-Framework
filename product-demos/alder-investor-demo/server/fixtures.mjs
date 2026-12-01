import { randomUUID } from "node:crypto";
import { demoName } from "../shared/branding.mjs";
import {
  emptyValues,
  fields,
  formProgress,
  sections as formSections,
  fieldComplete,
} from "../shared/application.mjs";
export const profile = {
  entity: "Northfield Family Office Ltd",
  country: "United Kingdom",
  registration: "DEMO-4821",
  contactName: "Alex Morgan",
  email: "alex@example.test",
  taxDetailsReady: true,
  signatoryDetailsReady: true,
};

export const funds = [
  {
    id: "credit-ii",
    name: `${demoName} Private Credit II`,
    shortName: "Private Credit II",
    strategy: "Private credit",
    currency: "GBP",
    eligibility: "Eligibility review required",
    documents: "Entity, tax and declarations",
    liquidity: "See current fund terms",
    guideId: "credit-guide",
    section: "4.2",
    excerpt:
      "Liquidity depends on the conditions in the fund documents. No redemption or dealing request is made by this workspace.",
  },
  {
    id: "infrastructure-ii",
    name: `${demoName} Infrastructure II`,
    shortName: "Infrastructure II",
    strategy: "Infrastructure",
    currency: "GBP",
    eligibility: "Eligibility review required",
    documents: "Entity, tax and declarations",
    liquidity: "See current fund terms",
    guideId: "infrastructure-guide",
    section: "5.1",
    excerpt:
      "Refer to the current fund documents for restrictions. The demo does not establish eligibility or investment suitability.",
  },
];

export const documents = [
  {
    id: "onboarding-guide",
    name: "Onboarding guide",
    section: "2.1",
    kind: "guide",
    approved: true,
    text: `# ${demoName} Onboarding Guide\n\nSynthetic demonstration document.\n\n## 2.1 Application readiness\nProvide company identity, an operations contact, tax details, signatory details, a current company registry extract and your own declaration confirmation. Existing records can prepare a draft. An uploaded extract is received for review, not verified by AI. Only the investor can confirm declarations. A request for review is not an investment subscription, signature, compliance clearance or transfer of money.\n\n## 2.2 Changes and assistance\nContact details may be saved to the draft when requested. Investor services can receive a help request. No email is sent by this demonstration. Never provide real personal or financial information.`,
  },
  ...funds.map((f) => ({
    id: f.guideId,
    name: `${f.name} guide`,
    section: f.section,
    kind: "guide",
    approved: true,
    text: `# ${f.name}\n\nSynthetic demonstration fund guide. Not an offer or investment advice.\n\n## Overview\nStrategy: ${f.strategy}. Base currency: ${f.currency}. ${f.eligibility}.\n\n## Onboarding documents\n${f.documents}.\n\n## ${f.section} Liquidity\n${f.excerpt}\n\nConsult an authorised adviser and the actual current fund documents for any real decision.`,
  })),
];

export function initialApplication() {
  return {
    ...emptyValues(),
    id: `APP-${randomUUID()}`,
    status: "DRAFT",
    schemaVersion: 2,
    fieldOrigins: {},
    prepared: false,
    declarationsConfirmed: false,
    registryReceived: false,
    revision: 1,
    updatedAt: new Date().toISOString(),
    activity: [],
  };
}

export function readiness(application) {
  const sections = formSections
    .filter((s) => s.id !== "review")
    .map((s) => {
      const required = fields.filter((f) => f.section === s.id && f.required);
      const missing = required.filter((f) => !fieldComplete(application, f));
      return {
        ...s,
        ready: !missing.length,
        missing: missing.map((f) => ({ name: f.name, label: f.label })),
        completed: required.length - missing.length,
        total: required.length,
      };
    });
  sections.push({
    id: "review",
    label: "Your final check",
    ready: Boolean(
      application.registryReceived && application.declarationsConfirmed,
    ),
    missing: [],
    note: "Documents are received, not compliance verified. Declarations require your own confirmation.",
  });
  return {
    sections,
    readyCount: sections.filter((s) => s.ready).length,
    total: sections.length,
    canRequestReview: sections.every((s) => s.ready),
    complianceApproved: false,
    investmentSubmitted: false,
    fields: formProgress(application),
    missingFields: fields
      .filter((f) => f.required && !fieldComplete(application, f))
      .map((f) => ({ name: f.name, label: f.label, section: f.section })),
  };
}
