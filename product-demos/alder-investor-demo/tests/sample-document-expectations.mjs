import assert from "node:assert/strict";

// Qualification expectations only. Never imported by the application or Brain.
const documented = {
  entity: "Northfield Family Office Ltd",
  registration: "DEMO-4821",
  incorporationDate: "2017-04-12",
  companyType: "Private limited company",
  country: "United Kingdom",
  businessActivity: "Family office investment management",
  addressLine1: "12 Example Street",
  city: "London",
  postcode: "SW1A 0DE",
  contactName: "Alex Morgan",
  contactRole: "Operations Director",
  email: "alex@example.test",
  preferredContact: "Email",
  taxCountry: "United Kingdom",
  taxId: "DEMO-TAX-4821",
  fatcaStatus: "Active NFFE",
  crsClassification: "Active NFE",
  vatNumber: "DEMO-VAT-4821",
  ownerName: "Jordan Ellis",
  ownerNationality: "British",
  ownerCountry: "United Kingdom",
  signatoryName: "Alex Morgan",
  signatoryRole: "Director",
  signatoryEmail: "alex@example.test",
  fundId: "Vega Investments Private Credit II",
  currency: "GBP",
  sourceOfFunds: "Retained company earnings",
  investmentHorizon: "5-10 years",
};
export const sampleDocumentValues = () => ({
  ...documented,
  phone: "+44 20 0000 4821",
  ownershipPercent: "100",
});
export function assertDocumentedFields(application) {
  for (const [key, value] of Object.entries(documented))
    assert.equal(application[key], value, `Actual document value for ${key}`);
  assert.equal(application.phone.replaceAll(/\D/g, ""), "442000004821");
  assert.equal(Number(application.ownershipPercent), 100);
  assert.equal(application.declarationsConfirmed, false);
}
