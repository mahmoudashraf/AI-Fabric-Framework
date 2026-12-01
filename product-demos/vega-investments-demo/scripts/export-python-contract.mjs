import { actions, assistantGoalInstructions, assistantPrompts } from "../brain/configuration.mjs";
import { fields } from "../shared/application.mjs";

// Generated integration contract, never customer data or credentials.
process.stdout.write(JSON.stringify({
  version: "vega-agent-contract.v1",
  actions,
  fields,
  instructions: [assistantGoalInstructions, assistantPrompts.systemPrompt,
    assistantPrompts.answerGenerationPrompt].join("\n\n"),
}, null, 2) + "\n");
