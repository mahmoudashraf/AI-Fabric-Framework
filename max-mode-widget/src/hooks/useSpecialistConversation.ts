import { useCallback, useEffect, useRef, useState, type Dispatch, type SetStateAction } from "react";
import type { MaxModeWidgetConfig } from "@/config";
import { specialistClient, type Review, type Work } from "@/api/specialist";
import type { ChatMessage } from "@/types";

type Approval = Review & { query: string; approved: boolean };
type Operation = "open" | "review" | "check" | "send" | "progress" | "resume" | "cancel";
type Attempt = { operation: Operation; key: string; text: string };

export function useSpecialistConversation(
  config: MaxModeWidgetConfig, query: string, setQuery: (text: string) => void,
  append: Dispatch<SetStateAction<ChatMessage[]>>, blocked: boolean,
) {
  const enabled = config.apiConfig.specialistConversations === true;
  const [conversation, setConversation] = useState("");
  const [approval, setApproval] = useState<Approval>();
  const [work, setWork] = useState<Work>();
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [retry, setRetry] = useState<Attempt>();
  const scope = useRef<AbortController>();
  const lock = useRef(false);
  const currentQuery = useRef(query);
  currentQuery.current = query;
  const latest = useRef(config);
  latest.current = config;

  useEffect(() => {
    if (!enabled) return;
    const controller = new AbortController();
    scope.current = controller;
    lock.current = false;
    setBusy(false);
    setConversation("");
    setApproval(undefined);
    setWork(undefined);
    setNotice("");
    setRetry(undefined);
    return () => { controller.abort(); append([]); setQuery(""); };
  }, [enabled, config.storageNamespace, config.apiConfig.defaultHeaders?.["X-CSRF-Token"],
    config.apiConfig.runtimeRoutes?.conversationMessageUrlTemplate, config.integrationMode, append, setQuery]);

  useEffect(() => {
    if (approval && approval.query !== query && !retry && !busy) {
      setApproval(undefined);
      setNotice("The request changed. Review access again before using an external specialist.");
    }
  }, [query, approval, retry, busy]);

  const execute = useCallback(async (operation: Operation, text = "", replay?: Attempt) => {
    const signal = scope.current?.signal;
    if (!enabled || !signal || signal.aborted || lock.current || blocked || (retry && !replay)) return;
    if ((operation === "review" || operation === "send" || operation === "resume") && text.length > 8000) {
      setNotice("Please shorten your request to 8,000 characters.");
      return;
    }
    if (work && !work.terminal && !["progress", "resume", "cancel"].includes(operation)) return;
    if (operation === "send" && approval) {
      if (!approval.approved || approval.query !== text) return;
      if (!replay && approval.expiresAt <= Date.now()) {
        setApproval(undefined);
        setNotice("Approval expired.");
        return;
      }
    }
    lock.current = true;
    setBusy(true);
    setNotice("");
    const attempt = replay ?? { operation, key: crypto.randomUUID(), text };
    try {
      const client = specialistClient(latest.current, signal);
      let id = conversation;
      let result: Work | undefined;
      if (!id) {
        const opened = await client.open();
        if (signal.aborted) return;
        id = opened.conversationId;
        if (opened.workId) result = await client.progress(id, opened.workId);
        if (signal.aborted) return;
        setConversation(id);
      }
      if (!result) {
        switch (operation) {
          case "review": {
            const intent = await client.review(id, text);
            if (!signal.aborted && currentQuery.current === text) setApproval({ ...intent, query: text, approved: false });
            break;
          }
          case "check": {
            if (!approval) return;
            const state = await client.status(id, approval);
            if (signal.aborted) return;
            if (state === "APPROVED") setApproval({ ...approval, approved: true });
            if (state === "DECLINED" || state === "EXPIRED") {
              setApproval(undefined);
              setNotice(state === "DECLINED" ? "Access declined." : "Approval expired.");
            }
            break;
          }
          case "progress":
            if (work) result = await client.progress(id, work.workId);
            break;
          case "send":
            result = await client.send(id, attempt.key, text, approval);
            break;
          case "resume":
          case "cancel":
            if (work) result = await client.control(id, work, attempt.key, operation === "cancel" ? "CANCEL" : "RESUME", text);
            break;
        }
        if (signal.aborted) return;
        if (result && text && (operation === "send" || operation === "resume")) {
          append(history => [...history, { id: attempt.key, content: text, timestamp: new Date().toISOString(), type: "user" }]);
          if (currentQuery.current === text) setQuery("");
          setApproval(undefined);
        }
      }
      if (signal.aborted) return;
      setRetry(undefined);
      if (result) {
        setWork(result);
        if (result.terminal) {
          const answer = result.answer;
          const messageId = "work-" + result.workId;
          if (answer) append(history => history.some(m => m.id === messageId) ? history : [...history, {
            id: messageId, content: answer, type: "ai", timestamp: new Date().toISOString(),
          }]);
          else setNotice(result.state === "CANCELLED" ? "Cancelled." : "Work ended without a manager-reviewed answer.");
        }
      }
    } catch {
      if (!signal.aborted) {
        setRetry(attempt);
        setNotice("Could not confirm the request. Check your sign-in and retry.");
      }
    } finally {
      if (!signal.aborted) { lock.current = false; setBusy(false); }
    }
  }, [enabled, conversation, work, approval, retry, blocked, append, setQuery]);

  useEffect(() => {
    if (!enabled || blocked || busy || retry) return;
    if (!conversation) { void execute("open"); return; }
    if (approval && !approval.approved) {
      const timer = setTimeout(() => void execute("check"), 1800);
      return () => clearTimeout(timer);
    }
    if (approval) {
      const timer = setTimeout(() => void execute("check"), Math.max(0, approval.expiresAt - Date.now()));
      return () => clearTimeout(timer);
    }
    if (work && !work.terminal && !work.resumable) {
      const timer = setTimeout(() => void execute("progress"), 1800);
      return () => clearTimeout(timer);
    }
  }, [enabled, conversation, busy, work, retry, approval, execute, blocked]);

  const active = work && !work.terminal ? work : undefined;
  const canSend = !blocked && !busy && !retry && !!conversation && (!active || active.needsInput)
    && (!approval || (approval.approved && approval.query === query && Date.now() < approval.expiresAt));
  return {
    enabled, busy, notice, active, canSend, approved: approval?.approved, reviewPath: approval?.reviewPath,
    canReview: !!conversation && !!query.trim() && !active && !approval && !blocked && !retry && !busy,
    review: () => void execute("review", query),
    discard: () => { setApproval(undefined); setNotice(""); },
    resume: () => void execute("resume"),
    cancel: () => void execute("cancel"),
    retry: retry ? () => void execute(retry.operation, retry.text, retry) : undefined,
    send: async (preset?: string) => {
      const text = preset ?? query;
      if (canSend && text.trim() && (!approval || !preset)) await execute(active ? "resume" : "send", text);
    },
  };
}
