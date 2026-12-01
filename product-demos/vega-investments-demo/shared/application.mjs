import { demoName } from "./branding.mjs";

const field = (name, label, section, options = {}) => ({
  name,
  label,
  section,
  required: true,
  type: "text",
  ...options,
});
export const sections = [
  {
    id: "company",
    label: "Company",
    description: "Legal entity and registered address",
  },
  { id: "contact", label: "Contacts", description: "Your day-to-day contact" },
  {
    id: "tax",
    label: "Tax & classification",
    description: "Tax residence and entity classification",
  },
  {
    id: "ownership",
    label: "Ownership",
    description: "Beneficial owner and authorised signatory",
  },
  {
    id: "investment",
    label: "Investment",
    description: "Draft preferences, not an investment instruction",
  },
  {
    id: "review",
    label: "Review",
    description: "Documents, declarations and final check",
  },
];
export const fields = [
  field("entity", "Legal company name", "company", {
    placeholder: "Northfield Family Office Ltd",
    wide: true,
  }),
  field("registration", "Company registration number", "company", {
    placeholder: "DEMO-4821",
  }),
  field("incorporationDate", "Date of incorporation", "company", {
    type: "date",
  }),
  field("companyType", "Legal structure", "company", {
    options: ["Private limited company", "Partnership", "Trust", "Other"],
  }),
  field("country", "Country of incorporation", "company", {
    placeholder: "United Kingdom",
  }),
  field("businessActivity", "Principal business activity", "company", {
    placeholder: "Family office investment management",
    wide: true,
  }),
  field("addressLine1", "Registered address", "company", {
    placeholder: "12 Example Street",
    wide: true,
  }),
  field("city", "Town / city", "company"),
  field("postcode", "Postal code", "company"),
  field("contactName", "Contact name", "contact"),
  field("contactRole", "Job title", "contact"),
  field("email", "Email address", "contact", {
    type: "email",
    placeholder: "name@example.test",
  }),
  field("phone", "Telephone", "contact", {
    type: "tel",
    placeholder: "+44 20 0000 0000",
  }),
  field("preferredContact", "Preferred contact method", "contact", {
    options: ["Email", "Phone"],
  }),
  field("taxCountry", "Country of tax residence", "tax"),
  field("taxId", "Tax identification number", "tax"),
  field("fatcaStatus", "FATCA classification", "tax", {
    options: ["Active NFFE", "Passive NFFE", "Financial institution", "Other"],
  }),
  field("crsClassification", "CRS classification", "tax", {
    options: ["Active NFE", "Passive NFE", "Financial institution", "Other"],
  }),
  field("vatNumber", "VAT number", "tax", { required: false }),
  field("ownerName", "Beneficial owner name", "ownership"),
  field("ownerNationality", "Nationality", "ownership"),
  field("ownerCountry", "Country of residence", "ownership"),
  field("ownershipPercent", "Ownership (%)", "ownership", {
    type: "number",
    min: 0.01,
    max: 100,
  }),
  field("signatoryName", "Authorised signatory", "ownership"),
  field("signatoryRole", "Signatory role", "ownership"),
  field("signatoryEmail", "Signatory email", "ownership", { type: "email" }),
  field("fundId", "Fund", "investment", {
    options: [`${demoName} Private Credit II`, `${demoName} Infrastructure II`],
  }),
  field("commitmentAmount", "Proposed commitment", "investment", {
    type: "number",
    min: 1,
    max: 1000000000,
  }),
  field("currency", "Currency", "investment", {
    options: ["GBP", "EUR", "USD"],
  }),
  field("sourceOfFunds", "Source of funds", "investment", {
    placeholder: "Retained company earnings",
    wide: true,
  }),
  field("investmentHorizon", "Investment horizon", "investment", {
    options: ["Under 3 years", "3-5 years", "5-10 years", "Over 10 years"],
  }),
  field("distributionPreference", "Income preference", "investment", {
    options: ["Distribute income", "Reinvest income"],
  }),
];
export const emptyValues = () =>
  Object.fromEntries(fields.map((f) => [f.name, ""]));
export const fieldComplete = (application, f) =>
  String(application[f.name] ?? "").trim().length > 0;
export function formProgress(application) {
  const required = fields.filter((f) => f.required);
  return {
    completed: required.filter((f) => fieldComplete(application, f)).length,
    total: required.length,
  };
}
export function validatePatch(input, section) {
  const permitted = fields.filter((f) => !section || f.section === section);
  if (
    !input ||
    typeof input !== "object" ||
    Array.isArray(input) ||
    !Object.keys(input).length
  )
    throw Object.assign(new Error("Provide at least one application field."), {
      status: 400,
    });
  const patch = {};
  for (const [key, raw] of Object.entries(input)) {
    const f = permitted.find((f) => f.name === key);
    if (!f)
      throw Object.assign(
        new Error("That field cannot be changed through this operation."),
        { status: 400 },
      );
    if (typeof raw !== "string" || raw.length > 1000)
      throw Object.assign(
        new Error(`${f.label} must be text under 1,000 characters.`),
        { status: 400 },
      );
    const value = raw.trim();
    if (value && f.options && !f.options.includes(value))
      throw Object.assign(new Error(`Choose a listed value for ${f.label}.`), {
        status: 400,
      });
    if (
      value &&
      f.type === "email" &&
      !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)
    )
      throw Object.assign(
        new Error(`Enter a valid ${f.label.toLowerCase()}.`),
        { status: 400 },
      );
    if (
      value &&
      f.type === "number" &&
      (!Number.isFinite(Number(value)) ||
        Number(value) < f.min ||
        Number(value) > f.max)
    )
      throw Object.assign(
        new Error(`${f.label} must be between ${f.min} and ${f.max}.`),
        { status: 400 },
      );
    if (
      value &&
      f.type === "date" &&
      (!/^\d{4}-\d{2}-\d{2}$/.test(value) ||
        !Number.isFinite(Date.parse(value)) ||
        new Date(value).toISOString().slice(0, 10) !== value)
    )
      throw Object.assign(
        new Error(`Enter a valid ${f.label.toLowerCase()}.`),
        { status: 400 },
      );
    patch[key] = value;
  }
  return patch;
}
