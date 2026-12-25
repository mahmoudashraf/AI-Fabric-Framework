import type { MaxModeWidgetConfig } from "@/config";

export type Review = { approvalHandle: string; reviewPath: string; expiresAt: number };
export type Work = {
  workId: string;
  state: string;
  terminal: boolean;
  revision: number;
  resumable: boolean;
  needsInput: boolean;
  questions: string[];
  assignments: { profile: string; execution: "EXTERNAL" | "INTERNAL"; state: string }[];
  answer?: string;
};

function requireValid(condition: unknown): asserts condition {
  if (!condition) throw new Error("Invalid specialist conversation.");
}

function id(value: unknown): string {
  requireValid(typeof value === "string" && /^[A-Za-z0-9][A-Za-z0-9._:-]{0,159}$/.test(value));
  return value;
}

// Never pass the adapter envelope, authorization metadata or unfinished output to chat history.
export function readWork(data: any, conversation: string, expected?: string): Work {
  requireValid(data?.success === true && data.conversationId === conversation
    && (data.type === "WORK_STATUS" || (!expected && data.type === "WORK_ACCEPTED"))
    && (!expected || data.workId === expected));
  const goal = data.goal;
  const complete = goal?.terminal === true && goal.state === "COMPLETE" && goal.reviewedByManager === true;
  const resumable = goal?.terminal === false && goal.canResume === true;
  requireValid(typeof goal?.state === "string" && /^[A-Z_]{1,64}$/.test(goal.state));
  if (data.type === "WORK_STATUS") {
    requireValid(typeof goal.terminal === "boolean" && Number.isSafeInteger(goal.requestRevision) && goal.requestRevision > 0);
  }
  return {
    workId: id(data.workId), state: goal.state, terminal: goal.terminal === true,
    revision: goal.requestRevision ?? 1, resumable, needsInput: resumable && goal.nextAction === "ANSWER_AND_RESUME",
    questions: resumable && Array.isArray(goal.questions)
      ? goal.questions.filter((q: unknown) => typeof q === "string").slice(0, 8) : [],
    assignments: Array.isArray(goal.assignments) ? goal.assignments.slice(-24).flatMap((a: any) =>
      (a?.execution === "EXTERNAL" || a?.execution === "INTERNAL") && typeof a.profile === "string"
        && typeof a.state === "string" ? [{ profile: id(a.profile), state: id(a.state), execution: a.execution }] : []) : [],
    answer: complete && typeof goal.answer === "string" && goal.answer.trim() ? goal.answer : undefined,
  };
}

export function specialistClient(config: MaxModeWidgetConfig, signal: AbortSignal) {
  const api = config.apiConfig;
  const token = api.defaultHeaders?.["X-CSRF-Token"];
  requireValid(config.integrationMode === "backend-mediated-private-runtime" && api.specialistConversations
    && api.fetchCredentials === "include" && token && window.location.protocol === "https:");
  const template = api.runtimeRoutes?.conversationMessageUrlTemplate;
  requireValid(template);
  const url = new URL(template, api.chatBaseUrl);
  requireValid(url.origin === window.location.origin && !url.search && !url.hash && !url.username && !url.password
    && /^\/api\/(?:[A-Za-z0-9_-]+\/)*conversations\/%7BconversationId%7D\/messages$/i.test(url.pathname));
  const base = url.pathname.split("/conversations/")[0] + "/conversations";

  async function call(path: string, body?: object, key?: string) {
    const response = await fetch(base + path, {
      signal: AbortSignal.any([signal, AbortSignal.timeout(15000)]), method: body ? "POST" : "GET",
      credentials: "same-origin", redirect: "error", cache: "no-store", mode: "same-origin",
      headers: { Accept: "application/json", "X-CSRF-Token": token!,
        ...(body ? { "Content-Type": "application/json" } : {}), ...(key ? { "Idempotency-Key": key } : {}) },
      body: body ? JSON.stringify(body) : undefined,
    });
    requireValid(response.ok);
    return response.json();
  }
  return {
    async open() {
      const result = await call("", {});
      return { conversationId: id(result.conversationId), workId: result.workId ? id(result.workId) : undefined };
    },
    async review(conversation: string, query: string): Promise<Review> {
      const data = await call("/" + id(conversation) + "/specialist-approvals", { query });
      requireValid(data.reviewPath === "/engage/review/" + conversation
        && Number.isSafeInteger(data.expiresAt) && data.expiresAt > Date.now()
        && typeof data.approvalHandle === "string" && /^[A-Za-z0-9_-]{16,256}$/.test(data.approvalHandle));
      return { approvalHandle: data.approvalHandle, reviewPath: data.reviewPath, expiresAt: data.expiresAt };
    },
    async status(conversation: string, review: Review) {
      if (Date.now() >= review.expiresAt) return "EXPIRED";
      const data = await call("/" + id(conversation) + "/specialist-approvals/status", { approvalHandle: review.approvalHandle });
      requireValid(["PENDING", "APPROVED", "DECLINED", "EXPIRED"].includes(data.state));
      return data.state as "PENDING" | "APPROVED" | "DECLINED" | "EXPIRED";
    },
    async send(conversation: string, key: string, query: string, review?: Review) {
      // The adapter enforces expiry; an already accepted key can still recover its original receipt.
      return readWork(await call("/" + id(conversation) + "/messages", {
        query, ...(review && { specialistApprovalHandle: review.approvalHandle }),
      }, key), conversation);
    },
    async progress(conversation: string, workId: string) {
      return readWork(await call("/" + id(conversation) + "/work/" + id(workId)), conversation, workId);
    },
    async control(conversation: string, work: Work, key: string, command: "CANCEL" | "RESUME", query?: string) {
      return readWork(await call("/" + id(conversation) + "/work/" + id(work.workId) + "/control", {
        command, requestRevision: work.revision, ...(query && { directive: { query } }),
      }, key), conversation, work.workId);
    },
  };
}
