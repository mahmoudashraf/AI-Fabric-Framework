import React, { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  ArrowLeft,
  ArrowRight,
  Building2,
  Braces,
  Check,
  CheckCircle2,
  ChevronDown,
  ClipboardCheck,
  FileText,
  FolderOpen,
  LayoutList,
  LoaderCircle,
  LogOut,
  MessageSquare,
  Paperclip,
  RefreshCw,
  Save,
  Send,
  ShieldCheck,
  Sparkles,
  Square,
  Upload,
  X,
} from "lucide-react";
import { fields, sections, fieldComplete } from "../shared/application.mjs";
import { demoName, demoDisclaimer } from "../shared/branding.mjs";
import "./styles.css";
import { PythonExperience } from "./PythonExperience.jsx";
import { documentStart, prepareSampleDocuments, startRequest } from "./demoStarter.mjs";

function takeInvitationCode() {
  const params = new URLSearchParams(window.location.hash.slice(1));
  if (!params.has("code")) return "";
  const [code, ...duplicates] = params.getAll("code");
  params.delete("code");
  const fragment = params.size ? `#${params}` : "";
  window.history.replaceState(window.history.state, "", window.location.pathname + window.location.search + fragment);
  return !duplicates.length && code.length <= 256 ? code : "";
}

function App() {
  const [pythonOpen, setPythonOpen] = useState(false);
  const [pythonBusy, setPythonBusy] = useState(false);
  const [declaration, setDeclaration] = useState(false);
  const [state, setState] = useState(null),
    [csrf, setCsrf] = useState("");
  const [opening, setOpening] = useState(true),
    [needsCode, setNeedsCode] = useState(false),
    [code, setCode] = useState("");
  const [mode, setMode] = useState("forms"),
    [section, setSection] = useState("company"),
    [form, setForm] = useState({});
  const [error, setError] = useState(""),
    [notice, setNotice] = useState(""),
    [busy, setBusy] = useState(false),
    [saving, setSaving] = useState(false);
  const [query, setQuery] = useState(""),
    [pendingQuery, setPendingQuery] = useState(""),
    [confirm, setConfirm] = useState(null);
  const [preparingRecords, setPreparingRecords] = useState(false);
  const fileRef = useRef(),
    endRef = useRef(),
    sendRef = useRef(),
    restoreRef = useRef(),
    retryExamples = useRef(false);
  async function call(path, options = {}) {
    const response = await fetch(path, {
      ...options,
      headers: {
        ...(options.raw ? {} : { "Content-Type": "application/json" }),
        ...(csrf ? { "X-CSRF-Token": csrf } : {}),
        ...options.headers,
      },
      body: options.raw
        ? options.body
        : options.body === undefined
          ? undefined
          : JSON.stringify(options.body),
    });
    const result = await response.json();
    if (!response.ok)
      throw new Error(result.error || "The operation could not be completed.");
    return result;
  }
  async function openSession(accessCode) {
    setOpening(true);
    setError("");
    try {
      const data = await call("/api/session", {
        method: "POST",
        body: { code: accessCode },
      });
      setState(data);
      setCsrf(data.csrf);
      setNeedsCode(false);
      setCode("");
    } catch (e) {
      setError(e.message);
    } finally {
      setOpening(false);
    }
  }
  useEffect(() => {
    (async () => {
      try {
        const invitation = takeInvitationCode();
        const existing = await fetch("/api/workspace");
        if (existing.ok) {
          const data = await existing.json();
          setState(data);
          setCsrf(data.csrf);
          return;
        }
        const bootstrap = await fetch("/api/bootstrap").then((r) => r.json());
        if (bootstrap.accessCodeRequired) {
          setNeedsCode(true);
          if (invitation) await openSession(invitation);
        } else {
          const data = await call("/api/session", { method: "POST", body: {} });
          setState(data);
          setCsrf(data.csrf);
        }
      } catch {
        setError("The application is unavailable. Refresh to try again.");
      } finally {
        setOpening(false);
      }
    })();
  }, []);
  useEffect(() => {
    if (state)
      setForm(
        Object.fromEntries(
          fields.map((f) => [f.name, state.application[f.name] || ""]),
        ),
      );
  }, [state?.application.revision]);
  useEffect(() => {
    const container = endRef.current?.parentElement;
    container?.scrollTo({
      top: container.scrollHeight,
      behavior: matchMedia("(prefers-reduced-motion: reduce)").matches
        ? "instant"
        : "smooth",
    });
  }, [state?.messages.length, pendingQuery, mode]);
  useEffect(() => {
    if (!busy) return;
    const timer = setInterval(
      () =>
        call("/api/workspace")
          .then(setState)
          .catch((e) => setError(e.message)),
      1800,
    );
    return () => clearInterval(timer);
  }, [busy]);
  useEffect(() => {
    if (!confirm) return;
    restoreRef.current = document.activeElement;
    const dialog = document.querySelector(".modal");
    dialog?.querySelector("button")?.focus();
    const key = (event) => {
      if (event.key === "Escape") setConfirm(null);
      if (event.key === "Tab" && dialog) {
        const buttons = [...dialog.querySelectorAll("button")];
        const first = buttons[0],
          last = buttons.at(-1);
        if (event.shiftKey && document.activeElement === first) {
          event.preventDefault();
          last.focus();
        } else if (!event.shiftKey && document.activeElement === last) {
          event.preventDefault();
          first.focus();
        }
      }
    };
    document.addEventListener("keydown", key);
    return () => {
      document.removeEventListener("keydown", key);
      restoreRef.current?.focus();
    };
  }, [confirm]);
  const app = state?.application;
  const applicationReference = app?.id.slice(0, 12).toUpperCase();
  useEffect(() => {
    setDeclaration(Boolean(app?.declarationsConfirmed));
  }, [app?.declarationsConfirmed]);
  const dirty = app && fields.some((f) => form[f.name] !== (app[f.name] || ""));
  function navigate(nextSection, nextMode = mode) {
    if (
      dirty &&
      !window.confirm(
        "Discard unsaved form changes? Saved application data will be kept.",
      )
    )
      return false;
    if (app)
      setForm(
        Object.fromEntries(fields.map((f) => [f.name, app[f.name] || ""])),
      );
    setSection(nextSection);
    setMode(nextMode);
    setError("");
    setNotice("");
    return true;
  }
  async function saveSection(next = false) {
    setSaving(true);
    setError("");
    try {
      const body = Object.fromEntries(
        fields
          .filter((f) => f.section === section)
          .map((f) => [f.name, form[f.name] || ""]),
      );
      setState(
        await call(`/api/application/sections/${section}`, {
          method: "PATCH",
          body,
        }),
      );
      setNotice("Your changes are saved.");
      if (next)
        setSection(
          sections[
            Math.min(
              sections.findIndex((s) => s.id === section) + 1,
              sections.length - 1,
            )
          ].id,
        );
    } catch (e) {
      setError(e.message);
    } finally {
      setSaving(false);
    }
  }
  async function upload(file) {
    const type =
      file.type === "application/pdf" || file.name.endsWith(".pdf")
        ? "application/pdf"
        : file.name.endsWith(".md")
          ? "text/markdown"
          : "text/plain";
    return call("/api/uploads/registry", {
      method: "POST",
      raw: true,
      headers: { "Content-Type": type, "X-File-Name": file.name },
      body: file,
    });
  }
  async function uploadFiles(files) {
    retryExamples.current = false;
    setSaving(true);
    setError("");
    try {
      for (const file of files) setState(await upload(file));
      setNotice(
        "Documents received. Text is ready; documents are not compliance verified.",
      );
    } catch (e) {
      setError(e.message);
    } finally {
      setSaving(false);
      if (fileRef.current) fileRef.current.value = "";
    }
  }
  const starter = documentStart(state?.uploads, retryExamples.current);
  function startFromDocuments() {
    if (busy || saving || pythonBusy || !state.brain.configured) return;
    if (mode !== "ai" && !navigate(section, "ai")) return;
    return send(startRequest, starter.useExamples);
  }
  async function send(text = query, useSampleRecords = false) {
    if (!text.trim() || busy || saving || (useSampleRecords && !state.brain.configured)) return;
    setPendingQuery(text);
    setQuery("");
    setBusy(true);
    setError("");
    setNotice("");
    try {
      if (useSampleRecords) {
        retryExamples.current = true;
        setPreparingRecords(true);
        await prepareSampleDocuments(state.uploads, upload, setState);
        retryExamples.current = false;
        setPreparingRecords(false);
      }
      setState(
        await call("/api/assistant/messages", {
          method: "POST",
          body: { query: text },
        }),
      );
    } catch (e) {
      setError(e.message);
      try {
        setState(await call("/api/workspace"));
      } catch {}
    } finally {
      setPreparingRecords(false);
      setBusy(false);
      setPendingQuery("");
      sendRef.current?.focus({ preventScroll: true });
    }
  }
  async function operation(path, body) {
    setSaving(true);
    setError("");
    try {
      const data = await call(path, {
        method: "POST",
        body,
        headers: { "Idempotency-Key": crypto.randomUUID() },
      });
      setState(data);
      if (path === "/api/application/reset") retryExamples.current = false;
      setNotice(data.receipt?.message || "Saved.");
      setConfirm(null);
      return true;
    } catch (e) {
      setError(e.message);
      return false;
    } finally {
      setSaving(false);
    }
  }
  function documentStartButton(className = "") {
    return <button type="button" className={`primary document-start ${className}`}
      title="Prepare your draft with AI" disabled={busy || saving || pythonBusy}
      onClick={startFromDocuments}><Sparkles size={16} /> {starter.label} <ArrowRight size={16} /></button>;
  }
  function DocumentList({ compact = false }) {
    return (
      <section className="document-vault" aria-label="Application documents">
        <div className="section-label">
          <FolderOpen size={17} />
          <h2>{compact ? "Application records" : "Your documents"}</h2>
          <span>{state.uploads.length}</span>
        </div>
        {state.brain.configured && (!compact || (state.messages.length > 0 && !busy)) &&
          documentStartButton("document-start--review")}
        {!compact && <button
          className="upload-zone"
          disabled={saving}
          onClick={() => fileRef.current.click()}
          onDragOver={(e) => e.preventDefault()}
          onDrop={(e) => {
            e.preventDefault();
            if (!saving) uploadFiles([...e.dataTransfer.files]);
          }}
        >
          {saving ? <LoaderCircle className="spin" /> : <Upload />}
          <strong>Upload documents</strong>
          <span>Text PDF, TXT or Markdown · up to 5 MB</span>
        </button>}
        <input
          hidden
          ref={fileRef}
          type="file"
          multiple
          accept=".pdf,.txt,.md"
          onChange={(e) => uploadFiles([...e.target.files])}
          aria-label="Upload application documents"
        />
        {state.uploads.map((u) => (
          <a
            className="document-row"
            key={u.id}
            href={`/api/uploads/${u.id}`}
            target="_blank"
            rel="noreferrer"
          >
            <FileText size={21} />
            <span>
              <strong>{u.name}</strong>
              <small>
                {u.characters
                  ? `${u.characters.toLocaleString()} characters ready`
                  : "Re-upload needed"}
                <span className="unverified">Not verified</span>
              </small>
            </span>
            <ArrowRight size={15} />
          </a>
        ))}
        {!compact && <p className="quiet small">
          Only documents in this browser session are available to your
          assistant. Never upload real personal or financial data.
        </p>}
      </section>
    );
  }
  if (opening && !state)
    return (
      <div className="gate">
        <LoaderCircle className="spin" />
        <p>Opening your application…</p>
      </div>
    );
  if (!state)
    return (
      <div className="gate">
        <div className="brand large">
          V<span>VEGA<small>INVESTMENTS</small></span>
        </div>
        <form onSubmit={(event) => { event.preventDefault(); openSession(code); }}>
          <span className="eyebrow">INVESTOR SERVICES · DEMONSTRATION</span>
          <h1>Welcome to your investor portal</h1>
          <label>
            Demo access code
            <input
              autoFocus
              required
              value={code}
              onChange={(e) => setCode(e.target.value)}
              type="password"
              autoComplete="off"
            />
          </label>
          <button className="primary" disabled={opening || !needsCode}>
            {opening ? "Opening…" : "Open application"}
            <ArrowRight size={16} />
          </button>
          {error && <p role="alert">{error}</p>}
        </form>
        <p className="small quiet">
          {demoDisclaimer}
        </p>
      </div>
    );
  const progress = state.readiness.fields,
    percent = Math.round((progress.completed / progress.total) * 100);
  return (
    <div className="portal">
      <header className="topbar">
        <div className="brand">
          V
          <span>
            VEGA<small>INVESTMENTS</small>
          </span>
        </div>
        <div className="top-links">
          <span className="demo-label">Independent demo by LoomAI</span>
          <ShieldCheck size={17} />
          <span className="avatar">AM</span>
          <span className="account-name">
            Alex Morgan<small>Investor workspace</small>
          </span>
        </div>
      </header>
      <aside className="sidebar">
        <div className="sidebar-title">YOUR WORKSPACE</div>
        <button
          className="nav-item active"
          onClick={() => navigate("company", "forms")}
        >
          <LayoutList size={18} />
          Applications<span>1</span>
        </button>
        <button
          className="nav-item"
          onClick={() => navigate("review", "forms")}
        >
          <FolderOpen size={18} />
          Documents<span>{state.uploads.length}</span>
        </button>
        <div className="sidebar-bottom">
          <img
            src="/assets/investor-services.webp"
            alt="Fictional investor services adviser"
          />
          <strong>Investor services</strong>
          <span>Demo support contact</span>
          <button className="text-button" onClick={() => setConfirm("help")}>
            <MessageSquare size={15} /> Request help
          </button>
        </div>
      </aside>
      <main className="main">
        <div className="breadcrumb">
          Applications <span>/</span> Corporate investor <span>/</span>{" "}
          <span title={app.id}>{applicationReference}</span>
        </div>
        <div className="page-heading">
          <div>
            <span className="eyebrow">
              NEW INVESTOR · APPLICATION {applicationReference}
            </span>
            <h1>Corporate investor application</h1>
            <p>
              {app.entity || "New company application"}
              <span className="status">
                {app.status === "REVIEW_REQUESTED"
                  ? "Review requested"
                  : "Draft"}
              </span>
            </p>
          </div>
          <button
            className="icon-button"
            title="Reset this demo application"
            aria-label="Reset demo"
            disabled={busy}
            onClick={() => setConfirm("reset")}
          >
            <RefreshCw size={18} />
          </button>
        </div>
        <div className="experience-bar">
          <div
            className="mode-switch"
            role="group"
            aria-label="Application experience"
          >
            <button
              aria-pressed={mode === "forms"}
              onClick={() => navigate(section, "forms")}
            >
              <LayoutList size={16} /> Application forms
            </button>
            <button
              aria-pressed={mode === "ai"}
              className={mode === "ai" ? "selected-ai" : ""}
              onClick={() => navigate(section, "ai")}
            >
              <Sparkles size={16} />
              {mode === "ai" ? "AI experience" : "Activate AI experience"}
            </button>
          </div>
          {mode === "forms" && section !== "review" && state.brain.configured && documentStartButton("document-start--toolbar")}
          <button className="python-entry secondary" aria-label="Try Python AI" onClick={() => setPythonOpen(true)}>
            {pythonBusy ? <LoaderCircle className="spin" size={17} /> : <Braces size={17} />}
            {pythonBusy ? "Python AI working" : "Try Python AI"}
          </button>
          <div className="field-progress">
            <span>
              <strong>{progress.completed}</strong> / {progress.total} required
              fields
            </span>
            <div
              role="progressbar"
              aria-label="Saved required fields"
              aria-valuenow={progress.completed}
              aria-valuemax={progress.total}
            >
              <i style={{ width: `${percent}%` }} />
            </div>
            <b>{percent}%</b>
          </div>
        </div>
        {error && (
          <div role="alert" className="banner error">
            <span>{error}</span>
            <button
              className="icon-button"
              aria-label="Dismiss error"
              onClick={() => setError("")}
            >
              <X size={16} />
            </button>
          </div>
        )}
        {notice && (
          <div role="status" className="banner notice">
            <CheckCircle2 size={17} />
            <span>{notice}</span>
            <button
              className="icon-button"
              aria-label="Dismiss notice"
              onClick={() => setNotice("")}
            >
              <X size={16} />
            </button>
          </div>
        )}
        {mode === "forms" ? (
          <>
            <nav className="form-tabs" aria-label="Application sections">
              {sections.map((s, i) => {
                const complete = state.readiness.sections.find(
                  (v) => v.id === s.id,
                )?.ready;
                return (
                  <button
                    key={s.id}
                    aria-current={section === s.id ? "step" : undefined}
                    onClick={() => navigate(s.id)}
                  >
                    <span className={complete ? "step complete" : "step"}>
                      {complete ? <Check size={13} /> : i + 1}
                    </span>
                    {s.label}
                  </button>
                );
              })}
            </nav>
            <div className="form-layout">
              <section className="form-surface" key={section}>
                <div className="form-title">
                  <div>
                    <span className="eyebrow">
                      SECTION {sections.findIndex((s) => s.id === section) + 1}{" "}
                      OF 6
                    </span>
                    <h2>{sections.find((s) => s.id === section).label}</h2>
                    <p>{sections.find((s) => s.id === section).description}</p>
                  </div>
                  <span className="quiet small">* Required</span>
                </div>
                {section !== "review" ? (
                  <form
                    id="application-form"
                    onSubmit={(e) => {
                      e.preventDefault();
                      saveSection(true);
                    }}
                  >
                    <div className="fields-grid">
                      {fields
                        .filter((f) => f.section === section)
                        .map((f) => (
                          <label className={f.wide ? "wide" : ""} key={f.name}>
                            {f.label}
                            {f.required && <span className="required"> *</span>}
                            {f.options ? (
                              <select
                                name={f.name}
                                value={form[f.name] || ""}
                                onChange={(e) =>
                                  setForm({ ...form, [f.name]: e.target.value })
                                }
                              >
                                <option value="">
                                  Choose {f.label.toLowerCase()}
                                </option>
                                {f.options.map((o) => (
                                  <option key={o}>{o}</option>
                                ))}
                              </select>
                            ) : (
                              <input
                                name={f.name}
                                type={f.type}
                                min={f.min}
                                max={f.max}
                                step={f.type === "number" ? "any" : undefined}
                                placeholder={f.placeholder || ""}
                                value={form[f.name] || ""}
                                onChange={(e) =>
                                  setForm({ ...form, [f.name]: e.target.value })
                                }
                              />
                            )}
                            {app.fieldOrigins?.[f.name] && (
                              <small
                                className={`field-source ${app.fieldOrigins[f.name].actor === "AI" ? "ai-source" : ""}`}
                              >
                                {app.fieldOrigins[f.name].actor === "AI" ? (
                                  <Sparkles size={11} />
                                ) : (
                                  <Check size={11} />
                                )}
                                {app.fieldOrigins[f.name].actor === "AI"
                                  ? "Saved by AI · review this value"
                                  : "Saved by you"}
                              </small>
                            )}
                          </label>
                        ))}
                    </div>
                    <div className="form-footer">
                      <span>
                        {dirty ? "Unsaved changes" : "All changes saved"}
                      </span>
                      <button
                        className="secondary"
                        type="button"
                        disabled={saving}
                        onClick={() => saveSection()}
                      >
                        <Save size={15} />
                        Save section
                      </button>
                      <button
                        className="primary"
                        type="submit"
                        disabled={saving}
                      >
                        Save & continue <ArrowRight size={16} />
                      </button>
                    </div>
                  </form>
                ) : (
                  <>
                    <DocumentList />
                    <div className="declarations">
                      <h3>Your declarations</h3>
                      <label className="checkbox">
                        <input
                          type="checkbox"
                          checked={declaration}
                          disabled={saving}
                          onChange={async (e) => {
                            const checked = e.target.checked;
                            setDeclaration(checked);
                            if (
                              !(await operation(
                                "/api/application/declarations",
                                { confirmed: checked },
                              ))
                            )
                              setDeclaration(app.declarationsConfirmed);
                          }}
                        />
                        <span>
                          I have reviewed this fictional draft and confirm the
                          demonstration declarations myself.
                        </span>
                      </label>
                      <p className="quiet small">
                        Your AI assistant cannot sign, confirm these
                        declarations, approve compliance or submit an
                        investment.
                      </p>
                    </div>
                    <button
                      className="primary"
                      disabled={
                        !state.readiness.canRequestReview ||
                        saving ||
                        app.status === "REVIEW_REQUESTED"
                      }
                      onClick={() => setConfirm("review")}
                    >
                      <ClipboardCheck size={17} />
                      {app.status === "REVIEW_REQUESTED"
                        ? "Review requested"
                        : "Request demo review"}
                    </button>
                  </>
                )}
              </section>
              <aside className="application-checklist">
                <span className="eyebrow">APPLICATION CHECKLIST</span>
                <h2>Ready for your next step</h2>
                {state.readiness.sections.map((s) => (
                  <button key={s.id} onClick={() => navigate(s.id)}>
                    <span className={s.ready ? "check-dot done" : "check-dot"}>
                      {s.ready ? <Check size={12} /> : null}
                    </span>
                    <span>
                      <strong>{s.label}</strong>
                      <small>
                        {s.id === "review"
                          ? app.declarationsConfirmed
                            ? "Confirmed by you"
                            : "Your final check needed"
                          : `${s.completed} of ${s.total} fields saved`}
                      </small>
                    </span>
                    <ArrowRight size={15} />
                  </button>
                ))}
                <p className="small quiet">
                  A saved draft is not compliance approval or an investment
                  instruction.
                </p>
              </aside>
            </div>
          </>
        ) : (
          <div className={`ai-layout${state.uploads.length ? "" : " ai-layout--no-records"}`}>
            <section
              className="conversation"
              aria-label="AI application assistant"
            >
              <header>
                <span className="assistant-mark">
                  <Sparkles size={20} />
                </span>
                <div>
                  <h2>Your application assistant</h2>
                  <span>
                    <i className={busy ? "live-dot working" : "live-dot"} />
                    {preparingRecords
                      ? "Preparing sample records"
                      : busy
                      ? "Working on your draft"
                      : state.brain.configured
                        ? "Configured Smart Brain"
                        : "Staging connection pending"}
                  </span>
                </div>
                <button
                  className="text-button"
                  onClick={() => navigate(section, "forms")}
                >
                  <ArrowLeft size={15} />
                  Return to forms
                </button>
              </header>
              <div className="messages" aria-live="polite">
                {!state.messages.length && !pendingQuery && (
                  <div className="assistant-welcome">
                    <Sparkles size={30} />
                    <h3>Let’s get your application ready.</h3>
                    <p>{starter.useExamples ? "No upload needed. Start with fictional records." : "Start with the records already attached to this application."}</p>
                    {state.brain.configured ? (
                      documentStartButton("start-experience")
                    ) : <p className="quiet small">AI is not connected. You can still explore the application forms.</p>}
                  </div>
                )}
                {state.messages.map((m) => (
                  <React.Fragment key={m.id}>
                    <div className="message user">
                      <span>You</span>
                      <p>{m.query}</p>
                    </div>
                    <div
                      className={`message assistant ${m.type === "ERROR" ? "failed" : ""}`}
                    >
                      <span>
                        <Sparkles size={13} />
                        {demoName} assistant
                        {m.type === "ERROR" && " · request incomplete"}
                        {m.execution?.mode === "AUTONOMOUS" && " · Autonomous"}
                      </span>
                      <p>{m.answer}</p>
                      <small>
                        {new Date(m.at).toLocaleTimeString([], {
                          hour: "2-digit",
                          minute: "2-digit",
                        })}
                      </small>
                    </div>
                  </React.Fragment>
                ))}
                {pendingQuery && (
                  <>
                    <div className="message user">
                      <span>You</span>
                      <p>{pendingQuery}</p>
                    </div>
                    <div className="thinking">
                      <LoaderCircle className="spin" size={16} />
                      <span>
                        {preparingRecords ? "Preparing fictional records…" : "Working with your documents and saved application…"}
                      </span>
                    </div>
                  </>
                )}
                <div ref={endRef} />
              </div>
              <form
                className="composer"
                onSubmit={(e) => {
                  e.preventDefault();
                  send();
                }}
              >
                <textarea
                  ref={sendRef}
                  aria-label="Message your application assistant"
                  placeholder="Ask a question or provide the missing details…"
                  value={query}
                  onChange={(e) => setQuery(e.target.value)}
                  disabled={busy}
                  rows={2}
                  maxLength={8000}
                  onKeyDown={(e) => {
                    if (e.key === "Enter" && !e.shiftKey) {
                      e.preventDefault();
                      send();
                    }
                  }}
                />
                <div>
                  <button
                    type="button"
                    className="icon-button"
                    title="Attach a document"
                    aria-label="Attach document"
                    disabled={saving || busy}
                    onClick={() => fileRef.current.click()}
                  >
                    <Paperclip size={18} />
                  </button>
                  <small>
                    Draft changes only. Your final check stays yours.
                  </small>
                  {busy ? (
                    <button
                      type="button"
                      className="secondary"
                      disabled={preparingRecords}
                      onClick={async () => {
                        try {
                          const data = await call("/api/assistant/cancel", {
                            method: "POST",
                            body: {},
                          });
                          setNotice(data.message);
                        } catch (e) {
                          setError(e.message);
                        }
                      }}
                    >
                      <Square size={13} />
                      Stop waiting
                    </button>
                  ) : (
                    <button
                      className="send"
                      type="submit"
                      disabled={!query.trim() || saving}
                      title="Send message"
                      aria-label="Send message"
                    >
                      <Send size={18} />
                    </button>
                  )}
                </div>
              </form>
            </section>
            <DocumentList compact />
            <aside className="saved-summary">
              <span className="eyebrow">SAVED APPLICATION</span>
              <h2>
                {progress.completed} <small>of {progress.total} fields</small>
              </h2>
              <p className="quiet small">
                {app.entity || "Company details not saved yet"}
              </p>
              {state.readiness.sections
                .filter((s) => s.id !== "review")
                .map((s) => (
                  <button
                    className="saved-section"
                    key={s.id}
                    onClick={() => navigate(s.id, "forms")}
                  >
                    <span className={s.ready ? "check-dot done" : "check-dot"}>
                      {s.ready && <Check size={12} />}
                    </span>
                    <span>
                      <strong>{s.label}</strong>
                      <small>
                        {s.completed} / {s.total} saved
                      </small>
                    </span>
                    <ArrowRight size={14} />
                  </button>
                ))}
              <div className="recent-saves">
                <h3>Recent activity</h3>
                {!app.activity.length && (
                  <p className="quiet small">No fields saved yet.</p>
                )}
                {app.activity.slice(0, 4).map((a) => (
                  <div key={a.id}>
                    <CheckCircle2 size={13} />
                    <span>
                      {a.label}
                      <small>
                        {new Date(a.at).toLocaleTimeString([], {
                          hour: "2-digit",
                          minute: "2-digit",
                        })}
                      </small>
                    </span>
                  </div>
                ))}
              </div>
              <button
                className="secondary full"
                onClick={() => navigate("company", "forms")}
              >
                <LayoutList size={15} />
                View saved forms
              </button>
              <span className="manual-boundary">
                <ShieldCheck size={16} />
                Declarations & final review are yours
              </span>
            </aside>
          </div>
        )}
        <footer className="portal-footer">
          {demoDisclaimer} No real investments, signatures or money.
          movement
          <span>
            Powered by <strong>LoomAI Smart Brain</strong>
          </span>
        </footer>
      </main>
      <PythonExperience open={pythonOpen} onClose={() => setPythonOpen(false)} state={state}
        onReturnToForms={() => { setPythonOpen(false); setMode("forms"); }}
        onSnapshot={setState} request={call} upload={upload} onActivity={setPythonBusy} />
      {confirm && (
        <div
          className="backdrop"
          onClick={(e) => {
            if (e.target === e.currentTarget) setConfirm(null);
          }}
        >
          <section
            role="dialog"
            aria-modal="true"
            aria-labelledby="modal-title"
            className="modal"
          >
            <button
              className="icon-button modal-close"
              aria-label="Close confirmation"
              onClick={() => setConfirm(null)}
            >
              <X size={18} />
            </button>
            <h2 id="modal-title">
              {confirm === "reset"
                ? "Start a fresh application?"
                : confirm === "review"
                  ? "Request a demonstration review?"
                  : "Request investor-services help?"}
            </h2>
            <p>
              {confirm === "reset"
                ? "This removes this session’s draft, uploaded documents and conversation. Other sessions are unaffected."
                : confirm === "review"
                  ? "The demo records your review request. It does not send an email, approve compliance or submit an investment."
                  : "A help request will be recorded in this demo only. No live agent or email will be contacted."}
            </p>
            <div>
              <button className="secondary" onClick={() => setConfirm(null)}>
                Cancel
              </button>
              <button
                className="primary"
                disabled={saving}
                onClick={() =>
                  operation(`/api/application/${confirm}`, { confirmed: true })
                }
              >
                {confirm === "reset" ? "Reset this demo" : "Confirm request"}
              </button>
            </div>
          </section>
        </div>
      )}
    </div>
  );
}
createRoot(document.getElementById("root")).render(<App />);
