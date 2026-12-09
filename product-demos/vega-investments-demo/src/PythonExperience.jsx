import React, { useEffect, useRef, useState } from "react";
import { ArrowLeft, Braces, CheckCircle2, FileText, LoaderCircle, Paperclip, Send, ShieldCheck, Square, X } from "lucide-react";
import { formProgress } from "../shared/application.mjs";
import { documentStart, prepareSampleDocuments, startRequest } from "./demoStarter.mjs";

export function PythonExperience({ open, onClose, onReturnToForms, state, onSnapshot, request, upload, onActivity }) {
  const [query, setQuery] = useState(""), [pending, setPending] = useState("");
  const [busy, setBusy] = useState(false), [uploading, setUploading] = useState(false);
  const [preparingRecords, setPreparingRecords] = useState(false);
  const [error, setError] = useState("");
  const dialog = useRef(), file = useRef(), end = useRef(), restore = useRef(), retryExamples = useRef(false);
  const messages = state.python?.messages || [], progress = formProgress(state.application);
  const starter = documentStart(state.uploads, retryExamples.current);
  useEffect(() => { onActivity(busy); }, [busy]);
  useEffect(() => {
    if (!open) return;
    restore.current = document.activeElement;
    const previous = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    dialog.current?.querySelector("button")?.focus();
    const key = event => {
      if (event.key === "Escape") onClose();
      if (event.key !== "Tab") return;
      const items = [...dialog.current.querySelectorAll("button:not(:disabled),textarea:not(:disabled),a[href]")];
      if (event.shiftKey && document.activeElement === items[0]) {
        event.preventDefault(); items.at(-1)?.focus();
      } else if (!event.shiftKey && document.activeElement === items.at(-1)) {
        event.preventDefault(); items[0]?.focus();
      }
    };
    document.addEventListener("keydown", key);
    return () => { document.body.style.overflow = previous;
      document.removeEventListener("keydown", key); restore.current?.focus(); };
  }, [open]);
  useEffect(() => { end.current?.scrollIntoView({ block: "nearest" }); }, [messages.length, pending, open]);
  useEffect(() => {
    if (!busy) return;
    const timer = setInterval(() => request("/api/workspace").then(onSnapshot)
      .catch(e => setError(e.message)), 1800);
    return () => clearInterval(timer);
  }, [busy]);
  async function send(text = query, useSampleRecords = false) {
    if (busy || uploading || !text.trim() || !state.python?.configured) return;
    setBusy(true); setPending(text); setQuery(""); setError("");
    try {
      if (useSampleRecords) {
        retryExamples.current = true;
        setPreparingRecords(true);
        await prepareSampleDocuments(state.uploads, upload, onSnapshot);
        retryExamples.current = false;
        setPreparingRecords(false);
      }
      onSnapshot(await request("/api/assistant/python/messages", {
        method: "POST", body: { query: text.trim() } }));
    } catch (e) { setError(e.message);
      await request("/api/workspace").then(onSnapshot).catch(() => {});
    } finally { setPreparingRecords(false); setBusy(false); setPending(""); }
  }
  async function uploadFiles(files) {
    retryExamples.current = false;
    setUploading(true); setError("");
    try { for (const f of files) onSnapshot(await upload(f)); }
    catch (e) { setError(e.message); }
    finally { setUploading(false); if (file.current) file.current.value = ""; }
  }
  return <div className="python-overlay" hidden={!open} onClick={e => { if (e.target === e.currentTarget) onClose(); }}>
    <section ref={dialog} className="python-panel" role="dialog" aria-modal="true" aria-labelledby="python-title">
      <header className="python-header">
        <span className="python-symbol"><Braces size={23} /></span>
        <div><h2 id="python-title">Your Python AI experience</h2><p>LangGraph agent · Same application, separate conversation</p></div>
        <button className="icon-button" title="Return to your application" aria-label="Close Python experience" onClick={onClose}><X size={20} /></button>
      </header>
      <div className="python-body">
        <aside className="python-documents">
          {state.uploads.length > 0 && <h3>Application records <span>{state.uploads.length}</span></h3>}
          <input ref={file} hidden type="file" accept=".pdf,.txt,.md" multiple onChange={e => uploadFiles([...e.target.files])} />
          {state.uploads.map(u => <a key={u.id} className="python-document" href={`/api/uploads/${u.id}`} target="_blank" rel="noreferrer"><FileText size={18}/><span>{u.name}<small>Text ready · Unverified</small></span></a>)}
          <div className="python-saved"><CheckCircle2 size={19}/><strong>{progress.completed} / {progress.total}</strong><span>Required fields saved</span></div>
          <button className="secondary full python-back" onClick={onReturnToForms}><ArrowLeft size={16}/> Back to saved forms</button>
          <p className="python-boundary"><ShieldCheck size={17}/> Declarations and final review stay yours.</p>
        </aside>
        <section className="conversation python-conversation" aria-label="Python application assistant">
          {error && <div className="banner error" role="alert">{error}<button className="icon-button" aria-label="Dismiss Python error" onClick={() => setError("")}><X size={16}/></button></div>}
          {!state.python?.configured && <div className="banner notice">Python AI is not connected yet. Your existing Brain and forms remain available.</div>}
          <div className="messages" aria-live="polite">
            {!messages.length && !pending && <div className="assistant-welcome"><Braces size={32}/><h3>Less paperwork. More progress.</h3><p>{starter.useExamples ? "No upload needed. Start with fictional records." : "Start with the records already attached to this application."}</p>{state.python?.configured && <button type="button" className="primary document-start start-experience" disabled={uploading} onClick={() => send(startRequest, starter.useExamples)}><Braces size={17}/> {starter.label} <Send size={16}/></button>}</div>}
            {messages.map(m => <React.Fragment key={m.id}><div className="message user"><span>You</span><p>{m.query}</p></div><div className="message assistant"><span><Braces size={13}/> Python assistant · Autonomous</span><p>{m.answer}</p><small>{m.execution?.steps || 0} tool steps · {m.execution?.modelCalls || 0} model calls</small></div></React.Fragment>)}
            {pending && <><div className="message user"><span>You</span><p>{pending}</p></div><div className="thinking"><LoaderCircle className="spin" size={16}/> {preparingRecords ? "Preparing fictional records…" : "Working with your documents and saved application…"}</div></>}
            <div ref={end}/>
          </div>
          <form className="composer" onSubmit={e => { e.preventDefault(); send(); }}>
            <textarea aria-label="Message Python assistant" placeholder="Ask a question or share the missing details…" rows={2} maxLength={8000} value={query} disabled={busy || !state.python?.configured} onChange={e => setQuery(e.target.value)} onKeyDown={e => {if(e.key === "Enter" && !e.shiftKey) { e.preventDefault(); send(); }}}/>
            <div><button type="button" className="icon-button" title="Attach a document" aria-label="Attach document" disabled={uploading || busy} onClick={() => file.current.click()}>{uploading ? <LoaderCircle size={17} className="spin"/> : <Paperclip size={17}/>}</button><small>Real draft saves. No investment submission.</small>{busy ? <button type="button" className="secondary" disabled={preparingRecords} onClick={async () => {try { await request("/api/assistant/python/cancel", {method:"POST",body:{}}); } catch(e) {setError(e.message);} }}><Square size={15}/> Stop</button> : <button className="primary" title="Send message" aria-label="Send to Python assistant" disabled={!query.trim() || uploading || !state.python?.configured}><Send size={17}/></button>}</div>
          </form>
        </section>
      </div>
    </section>
  </div>;
}
