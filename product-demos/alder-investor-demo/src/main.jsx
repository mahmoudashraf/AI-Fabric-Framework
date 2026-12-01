import React, { useEffect, useId, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  Activity,
  ArrowDown,
  ArrowRight,
  ArrowUpRight,
  Bell,
  BookOpen,
  Building2,
  Check,
  CheckCheck,
  CheckCircle2,
  ChevronDown,
  ChevronRight,
  ClipboardCheck,
  ClipboardList,
  Download,
  ExternalLink,
  FileText,
  FolderOpen,
  GitBranch,
  Home,
  Info,
  LayoutDashboard,
  LayoutGrid,
  Link2,
  LoaderCircle,
  Mail,
  MessageSquare,
  PanelRightClose,
  Paperclip,
  Pencil,
  RefreshCw,
  Send,
  ShieldCheck,
  Sparkles,
  Square,
  TriangleAlert,
  Upload,
  X,
} from "lucide-react";
import "./styles.css";

const layouts = [
  "overview",
  "application",
  "comparison",
  "documents",
  "canvas",
];
const viewTitles = {
  overview: "Your investor workspace",
  application: "Prepare our investor application",
  comparison: "Compare the details that matter",
  documents: "Your documents, in one place",
  canvas: "Get our application ready for review",
};
const prompts = [
  [
    "Prepare my application",
    "Use our existing company records to prepare the application draft. Show only what is missing in the application workspace.",
  ],
  [
    "Compare the guides",
    "Compare the onboarding and liquidity terms of the two funds using the approved guides, and open the comparison workspace.",
  ],
  [
    "What is missing?",
    "Check the current application, explain what is still missing, and open the application workspace focused on the next required item.",
  ],
];

function App() {
  const [state, setState] = useState(null),
    [csrf, setCsrf] = useState(""),
    [codeNeeded, setCodeNeeded] = useState(false);
  const [code, setCode] = useState(""),
    [opening, setOpening] = useState(true),
    [error, setError] = useState("");
  const [view, setView] = useState(
    layouts.includes(location.hash.slice(1))
      ? location.hash.slice(1)
      : layouts.includes(sessionStorage.getItem("alder-view"))
        ? sessionStorage.getItem("alder-view")
        : "application",
  );
  const [focus, setFocus] = useState("overview"),
    [query, setQuery] = useState(""),
    [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState(""),
    [document, setDocument] = useState(null),
    [panel, setPanel] = useState(null);
  const [contact, setContact] = useState(null),
    [pending, setPending] = useState(""),
    [confirmReview, setConfirmReview] = useState(false);
  const [fullForm, setFullForm] = useState(false),
    [selectedTerm, setSelectedTerm] = useState("liquidity");
  const fileInput = useRef(null),
    commandInput = useRef(null),
    restoreFocus = useRef(null);

  async function call(path, options = {}) {
    const headers = {
      ...(options.raw ? {} : { "Content-Type": "application/json" }),
      ...(csrf ? { "X-CSRF-Token": csrf } : {}),
      ...options.headers,
    };
    const response = await fetch(path, {
      ...options,
      headers,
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
  async function openSession(accessCode = "") {
    setOpening(true);
    setError("");
    try {
      const data = await call("/api/session", {
        method: "POST",
        body: { code: accessCode },
      });
      setState(data);
      setCsrf(data.csrf);
      setCodeNeeded(false);
    } catch (e) {
      setError(e.message);
    } finally {
      setOpening(false);
    }
  }
  useEffect(() => {
    fetch("/api/bootstrap")
      .then((r) => r.json())
      .then((data) => {
        if (data.accessCodeRequired) {
          setCodeNeeded(true);
          setOpening(false);
        } else openSession();
      })
      .catch(() => {
        setError("The demo backend is unavailable.");
        setOpening(false);
      });
  }, []);
  useEffect(() => {
    const handler = () => {
      if (layouts.includes(location.hash.slice(1)))
        setView(location.hash.slice(1));
    };
    window.addEventListener("hashchange", handler);
    return () => window.removeEventListener("hashchange", handler);
  }, []);
  useEffect(() => {
    if (!panel && !document && !contact && !confirmReview) return;
    restoreFocus.current = window.document.activeElement;
    const close = (event) => {
      if (event.key === "Escape") {
        setPanel(null);
        setDocument(null);
        setContact(null);
        setConfirmReview(false);
        restoreFocus.current?.focus();
      }
    };
    window.addEventListener("keydown", close);
    return () => window.removeEventListener("keydown", close);
  }, [panel, document, contact, confirmReview]);
  const navigate = (layout) => {
    setView(layout);
    location.hash = layout;
    setFullForm(false);
    setError("");
  };
  const apply = (data) => setState((previous) => ({ ...previous, ...data }));
  async function mutate(path, body, key) {
    setPending(path);
    setError("");
    try {
      const data = await call(path, {
        method: path.endsWith("/contact") ? "PATCH" : "POST",
        body,
        headers: key ? { "Idempotency-Key": key } : {},
      });
      apply(data);
      return data;
    } catch (e) {
      setError(e.message);
      return null;
    } finally {
      setPending("");
    }
  }
  async function ask(text) {
    if (busy || !text.trim()) return;
    setBusy(true);
    setError("");
    setNotice("");
    setQuery("");
    try {
      const data = await call("/api/assistant/messages", {
        method: "POST",
        body: { query: text },
      });
      apply(data);
      if (data.message.workspace) {
        navigate(data.message.workspace.layout);
        setFocus(data.message.workspace.focus);
      }
    } catch (e) {
      setError(e.message);
      setQuery(text);
      const fresh = await call("/api/workspace").catch(() => null);
      if (fresh) apply(fresh);
    } finally {
      setBusy(false);
    }
  }
  async function upload(file) {
    if (!file) return;
    setPending("upload");
    setError("");
    try {
      const type =
        file.type ||
        (file.name.toLowerCase().endsWith(".md")
          ? "text/markdown"
          : "text/plain");
      const data = await call("/api/uploads/registry", {
        method: "POST",
        raw: true,
        body: file,
        headers: { "Content-Type": type, "X-File-Name": file.name },
      });
      apply(data);
      setNotice(
        "Current extract received for review. Its contents have not been verified.",
      );
    } catch (e) {
      setError(e.message);
    } finally {
      setPending("");
      if (fileInput.current) fileInput.current.value = "";
    }
  }
  async function readDocument(id) {
    try {
      setDocument(await call(`/api/documents/${id}`));
    } catch (e) {
      setError(e.message);
    }
  }
  async function help() {
    const data = await mutate("/api/application/help", {}, crypto.randomUUID());
    if (data) setNotice(data.receipt.message);
  }
  const showUpload = () => fileInput.current?.click();
  const closeOverlay = () => {
    setDocument(null);
    setContact(null);
    setConfirmReview(false);
    setPanel(null);
    restoreFocus.current?.focus();
  };
  const trapFocus = (event) => {
    if (event.key !== "Tab") return;
    const controls = [
      ...event.currentTarget.querySelectorAll(
        'button:not(:disabled),a[href],input:not(:disabled),textarea:not(:disabled),[tabindex="0"]',
      ),
    ];
    const first = controls[0],
      last = controls.at(-1);
    if (event.shiftKey && window.document.activeElement === first) {
      event.preventDefault();
      last?.focus();
    }
    if (!event.shiftKey && window.document.activeElement === last) {
      event.preventDefault();
      first?.focus();
    }
  };

  if (!state)
    return (
      <div className="entry">
        <div className="entry-logo">
          ALDER<span>Investor workspace</span>
        </div>
        <main className="entry-main">
          <div className="entry-mark">
            <ShieldCheck size={30} />
          </div>
          <h1>Welcome to your workspace</h1>
          <p>
            Independent LoomAI demonstration. All investor and fund records are
            synthetic.
          </p>
          {opening ? (
            <div className="loading">
              <LoaderCircle className="spin" />
              Opening your session
            </div>
          ) : (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                openSession(code);
              }}
            >
              {codeNeeded && (
                <label>
                  Demo access code
                  <input
                    type="password"
                    autoComplete="off"
                    value={code}
                    onChange={(e) => setCode(e.target.value)}
                    required
                  />
                </label>
              )}
              <button className="primary" type="submit">
                Open investor workspace
                <ArrowRight size={16} />
              </button>
            </form>
          )}
          {error && (
            <p role="alert" className="error-text">
              {error}
            </p>
          )}
          <small>
            Use demonstration information only. No real investment services.
          </small>
        </main>
      </div>
    );

  const app = state.application,
    ready = state.readiness,
    last = state.messages.at(-1),
    stage = app.status === "REVIEW_REQUESTED";
  const declaration = (
    <label className="declaration">
      <input
        type="checkbox"
        checked={app.declarationsConfirmed}
        disabled={Boolean(pending)}
        onChange={(e) =>
          mutate("/api/application/declarations", {
            confirmed: e.target.checked,
          })
        }
      />
      <span>
        <strong>I confirm the declarations are accurate</strong>
        <small>
          Your confirmation only. This is not a signature or investment
          submission.
        </small>
      </span>
    </label>
  );
  const sourceList = (
    <div className="source-list">
      {[
        ["Company profile", "Existing record", Building2],
        ["Tax details", "Existing record", FileText],
        ["Onboarding guide", "Approved guide", BookOpen],
      ].map(([label, status, Icon]) => (
        <button
          key={label}
          onClick={() =>
            label === "Onboarding guide"
              ? readDocument("onboarding-guide")
              : setPanel("profile")
          }
        >
          <Icon size={17} />
          <span>{label}</span>
          <small>{status}</small>
        </button>
      ))}
    </div>
  );
  const uploadArea = (
    <button
      className="dropzone"
      disabled={Boolean(pending)}
      onClick={showUpload}
      onDragOver={(e) => e.preventDefault()}
      onDrop={(e) => {
        e.preventDefault();
        upload(e.dataTransfer.files[0]);
      }}
    >
      {pending === "upload" ? (
        <LoaderCircle className="spin" size={25} />
      ) : (
        <Upload size={25} />
      )}
      <span>
        <strong>
          {app.registryReceived
            ? "Replace current extract"
            : "Add a current extract"}
        </strong>
        <small>PDF, TXT or Markdown · Up to 5 MB</small>
      </span>
      <span className="text-link">Choose file</span>
    </button>
  );
  const human = (
    <div className="human">
      <img
        src="/assets/investor-services.webp"
        alt="Fictional investor-services representative"
      />
      <div>
        <strong>Jamie Taylor</strong>
        <small>Demo investor services</small>
        <button className="link" onClick={help} disabled={Boolean(pending)}>
          Ask for help
          <ArrowUpRight size={13} />
        </button>
      </div>
    </div>
  );
  const review = (
    <>
      <button
        className="primary review-button"
        disabled={!ready.canRequestReview || Boolean(pending) || stage}
        onClick={() => setConfirmReview(true)}
      >
        {stage ? (
          <>
            <CheckCircle2 size={17} />
            Review requested
          </>
        ) : (
          <>
            Request review
            <ArrowRight size={17} />
          </>
        )}
      </button>
      <small className="muted">
        {stage
          ? "Request recorded. No investment submitted."
          : ready.canRequestReview
            ? "Review the draft, then confirm your request."
            : `Complete the ${ready.total - ready.readyCount} remaining requirement${ready.total - ready.readyCount === 1 ? "" : "s"} first.`}
      </small>
    </>
  );

  return (
    <div className="app-shell">
      <header className="topbar">
        <a
          className="brand"
          href="#overview"
          onClick={() => navigate("overview")}
        >
          ALDER
        </a>
        <span className="topbar-divider" />
        <span className="workspace-label">Investor workspace</span>
        <span className="concept">Independent concept</span>
        <div className="account">
          Northfield Family Office<span className="avatar">NF</span>
        </div>
      </header>
      <nav className="rail" aria-label="Workspace navigation">
        {[
          [Home, "Overview", "overview"],
          [LayoutDashboard, "Compare", "comparison"],
          [FolderOpen, "Documents", "documents"],
          [ClipboardCheck, "Application", "application"],
        ].map(([Icon, label, id]) => (
          <button
            key={id}
            className={view === id ? "selected" : ""}
            onClick={() => navigate(id)}
            aria-current={view === id ? "page" : undefined}
          >
            <Icon size={22} />
            <span>{label}</span>
          </button>
        ))}
        <button
          className={view === "canvas" ? "selected rail-bottom" : "rail-bottom"}
          onClick={() => navigate("canvas")}
          title="Goal canvas"
        >
          <GitBranch size={22} />
          <span>Canvas</span>
        </button>
      </nav>
      <main className="main">
        <div className="breadcrumb">
          <button onClick={() => navigate("overview")}>Workspace</button>
          <ChevronRight size={13} />
          <span>
            {view === "comparison"
              ? "Document comparison"
              : view === "documents"
                ? "Documents"
                : "APP-1048"}
          </span>
          <button className="save-status" onClick={() => setPanel("activity")}>
            <Check size={14} />
            {stage ? "Review requested" : "Saved draft"}
            <span>{formatTime(app.updatedAt)}</span>
          </button>
        </div>
        <div className="heading">
          <div>
            <h1>{viewTitles[view]}</h1>
            <p>
              {view === "comparison"
                ? "Two approved fund guides · No investment recommendation"
                : "Alder Private Credit II · Northfield Family Office Ltd"}
            </p>
          </div>
          <div className="view-switch" aria-label="Application presentation">
            {view === "comparison" ? (
              <button
                onClick={() => {
                  setNotice(
                    "Your comparison is saved in this browser session.",
                  );
                  sessionStorage.setItem("alder-view", "comparison");
                }}
              >
                <Check size={15} />
                Save view
              </button>
            ) : (
              <>
                <button
                  className={!fullForm && view !== "canvas" ? "active" : ""}
                  onClick={() => {
                    navigate("application");
                    setFullForm(false);
                  }}
                >
                  Workspace
                </button>
                <button
                  className={fullForm ? "active" : ""}
                  onClick={() => {
                    navigate("application");
                    setFullForm(true);
                  }}
                >
                  Full form
                </button>
              </>
            )}
          </div>
        </div>

        {!state.brain.configured && (
          <div className="connection-notice">
            <Info size={16} />
            <span>
              Staging Brain connection pending. Manual controls work; AI
              requests are unavailable until connected.
            </span>
          </div>
        )}
        {error && (
          <div className="banner error" role="alert">
            <TriangleAlert size={17} />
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
          <div className="banner success" role="status">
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

        {view === "overview" ? (
          <>
            <div className="overview-intent">
              <Sparkles size={25} />
              <div>
                <h2>What would you like to get ready?</h2>
                <p>Your records, documents and next steps, brought together.</p>
              </div>
              <button
                className="primary"
                onClick={() => commandInput.current?.focus()}
              >
                Ask your Brain
                <Sparkles size={16} />
              </button>
            </div>
            <div className="stats">
              <div>
                <small>Committed capital · Synthetic</small>
                <strong>£1,250,000</strong>
              </div>
              <div>
                <small>Reported NAV · Synthetic</small>
                <strong>£1,312,500</strong>
              </div>
              <div>
                <small>Application readiness</small>
                <strong>
                  {ready.readyCount}
                  <em> / {ready.total} sections</em>
                </strong>
              </div>
            </div>
            <section className="overview-section">
              <div className="section-title">
                <h2>Your next step</h2>
                <span className="badge amber">
                  {stage ? "In review" : "Draft application"}
                </span>
              </div>
              <div className="application-row">
                <div className="fund-mark">
                  <Building2 />
                </div>
                <div>
                  <strong>Alder Private Credit II</strong>
                  <p>Prepare the remaining documents, then request a review.</p>
                </div>
                <button
                  className="primary"
                  onClick={() => navigate("application")}
                >
                  Continue application
                  <ArrowRight size={16} />
                </button>
              </div>
            </section>
            <section className="overview-section">
              <div className="section-title">
                <h2>Explore with AI</h2>
                <span className="muted">
                  Your choice. No automatic requests.
                </span>
              </div>
              <div className="intent-grid">
                {prompts.map(([label, text], i) => (
                  <button
                    key={label}
                    className="intent-tile"
                    disabled={busy}
                    onClick={() => ask(text)}
                  >
                    {i === 0 ? (
                      <ClipboardList />
                    ) : i === 1 ? (
                      <LayoutGrid />
                    ) : (
                      <ShieldCheck />
                    )}
                    <strong>{label}</strong>
                    <ArrowRight size={18} />
                  </button>
                ))}
              </div>
            </section>
          </>
        ) : (
          <>
            <div className="goal-strip">
              <Sparkles size={18} />
              <span>
                {view === "comparison"
                  ? "Compare the onboarding and liquidity terms. Show the evidence."
                  : view === "documents"
                    ? "Keep the approved guidance close. Add what your application needs."
                    : "Use our company records and show me only what is missing."}
              </span>
              <button
                className="link"
                onClick={() => commandInput.current?.focus()}
              >
                Change goal
                <ChevronRight size={14} />
              </button>
            </div>
            {view === "application" && (
              <>
                <div className="stepper" aria-label="Application progress">
                  {[
                    ["Company matched", true],
                    ["Draft ready", Boolean(app.entity && app.email)],
                    ["Resolve remaining items", ready.canRequestReview],
                    ["Request review", stage],
                  ].map(([text, done], i) => (
                    <div
                      key={text}
                      className={done ? "done" : i === 2 ? "current" : ""}
                    >
                      <span>{done ? <Check size={15} /> : i + 1}</span>
                      <strong>{text}</strong>
                    </div>
                  ))}
                </div>
                <div
                  className={`application-grid ${fullForm ? "full-form" : ""}`}
                >
                  <section className="sources-column">
                    <h2>Your source material</h2>
                    <div className="registry-source">
                      <DocumentThumb label="Company registry extract" />
                      <div>
                        <strong>Company registry extract</strong>
                        <span
                          className={`badge ${app.registryReceived ? "green" : "amber"}`}
                        >
                          {app.registryReceived
                            ? "Received, unverified"
                            : "Current copy needed"}
                        </span>
                        <p>
                          {app.registryReceived
                            ? state.uploads[0]?.name
                            : "A current extract is still required."}
                        </p>
                      </div>
                    </div>
                    {sourceList}
                    {uploadArea}
                  </section>
                  <section
                    className={`draft-column ${focus === "contact" ? "focused" : ""}`}
                  >
                    <div className="section-title">
                      <h2>
                        {fullForm
                          ? "Application details"
                          : "Prepared from your records"}
                      </h2>
                      <button
                        className="icon-button"
                        title="Edit contact details"
                        onClick={() =>
                          setContact({
                            contactName: app.contactName,
                            email: app.email,
                          })
                        }
                      >
                        <Pencil size={16} />
                      </button>
                    </div>
                    <dl className="draft-fields">
                      {[
                        ["Entity", app.entity],
                        ["Country", app.country],
                        ["Registration", app.registration],
                        ["Operations contact", app.contactName],
                        ["Email", app.email],
                      ].map(([label, value]) => (
                        <div
                          key={label}
                          className={
                            label === "Email" &&
                            app.activity.some((x) =>
                              x.label.includes("Contact"),
                            )
                              ? "changed"
                              : ""
                          }
                        >
                          <dt>{label}</dt>
                          <dd>{value}</dd>
                        </div>
                      ))}
                    </dl>
                    <button
                      className="change-link"
                      onClick={() => setPanel("activity")}
                    >
                      <Activity size={15} />
                      Review saved activity
                      <ChevronRight size={15} />
                    </button>
                    {fullForm && (
                      <ContactEditor
                        application={app}
                        disabled={Boolean(pending)}
                        onSave={(values) =>
                          mutate("/api/application/contact", values)
                        }
                      />
                    )}
                    <div className="declaration-section">
                      {declaration}
                      <button
                        className="link small"
                        onClick={() => readDocument("onboarding-guide")}
                      >
                        Read the declaration guidance
                        <ExternalLink size={13} />
                      </button>
                    </div>
                  </section>
                  <aside className="readiness-column">
                    <h2>Ready when you are</h2>
                    <div className="ready-count">
                      <strong>
                        {ready.readyCount} of {ready.total}
                      </strong>
                      <span>sections prepared</span>
                    </div>
                    <Readiness sections={ready.sections} />
                    {human}
                    <div className="review-area">{review}</div>
                    <button
                      className="link small"
                      onClick={() => navigate("canvas")}
                    >
                      <GitBranch size={15} />
                      See the goal canvas
                    </button>
                  </aside>
                </div>
              </>
            )}
            {view === "comparison" && (
              <>
                <div className="comparison-tabs">
                  <span className="active">Compare</span>
                  <button onClick={() => navigate("documents")}>Sources</button>
                  <button onClick={() => setPanel("note")}>Draft a note</button>
                  <small>2 guides compared</small>
                </div>
                <div className="comparison-grid">
                  <section>
                    <div className="fund-headers">
                      {state.funds.map((f) => (
                        <div key={f.id}>
                          <DocumentThumb label={f.shortName} small />
                          <div>
                            <h2>{f.name}</h2>
                            <p>Approved fund guide · Synthetic</p>
                            <span className="badge green">
                              <Check size={12} />
                              Approved source
                            </span>
                          </div>
                        </div>
                      ))}
                    </div>
                    <div className="table-scroll">
                      <table>
                        <thead>
                          <tr>
                            <th>Compare by</th>
                            {state.funds.map((f) => (
                              <th key={f.id}>{f.shortName}</th>
                            ))}
                          </tr>
                        </thead>
                        <tbody>
                          {[
                            ["strategy", "Strategy"],
                            ["currency", "Base currency"],
                            ["eligibility", "Investor eligibility"],
                            ["documents", "Subscription documents"],
                            ["liquidity", "Liquidity terms"],
                          ].map(([key, label]) => (
                            <tr
                              key={key}
                              className={
                                selectedTerm === key ? "selected-row" : ""
                              }
                            >
                              <th>
                                <button onClick={() => setSelectedTerm(key)}>
                                  {label}
                                </button>
                              </th>
                              {state.funds.map((f) => (
                                <td key={f.id}>
                                  <button
                                    onClick={() => {
                                      setSelectedTerm(key);
                                      if (key !== "liquidity")
                                        readDocument(f.guideId);
                                    }}
                                  >
                                    {f[key]}
                                    {key === "liquidity" && (
                                      <span className="text-link">
                                        Guide §{f.section}
                                      </span>
                                    )}
                                  </button>
                                </td>
                              ))}
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                    <section className="excerpts">
                      <h3>
                        {selectedTerm === "liquidity"
                          ? "Selected source excerpts"
                          : "Inspect the source"}
                      </h3>
                      <div>
                        {state.funds.map((f) => (
                          <article key={f.id}>
                            <strong>
                              <FileText size={15} />
                              Guide §{f.section}
                              <small>{f.shortName}</small>
                            </strong>
                            <p>{f.excerpt}</p>
                            <button
                              className="link"
                              onClick={() => readDocument(f.guideId)}
                            >
                              <ExternalLink size={14} />
                              Open original guide
                            </button>
                          </article>
                        ))}
                      </div>
                    </section>
                    <div className="source-shelf">
                      <strong>Source shelf</strong>
                      {state.documents.map((d) => (
                        <button key={d.id} onClick={() => readDocument(d.id)}>
                          <DocumentThumb label={d.name} small />
                          <span>
                            {d.name}
                            <small>Approved · Synthetic</small>
                          </span>
                        </button>
                      ))}
                    </div>
                  </section>
                  <aside className="adviser-column">
                    <h2>Questions for your adviser</h2>
                    <button
                      className="question"
                      onClick={() => {
                        setQuery(
                          "Explain the liquidity terms in the approved guides without recommending an investment.",
                        );
                        commandInput.current?.focus();
                      }}
                    >
                      <span>1</span>How do these liquidity terms fit our
                      requirements?
                      <Pencil size={14} />
                    </button>
                    <button
                      className="question"
                      onClick={() => setPanel("note")}
                    >
                      <span>2</span>Which commitments need separate review?
                      <Pencil size={14} />
                    </button>
                    <div className="adviser-note">
                      <h2>Draft a note</h2>
                      <NoteComposer />
                    </div>
                    <p className="warning-note">
                      <TriangleAlert size={16} />
                      Confirm current terms with your authorised adviser.
                    </p>
                  </aside>
                </div>
              </>
            )}
            {view === "documents" && (
              <section className="document-library">
                <div className="section-title">
                  <h2>Approved guidance</h2>
                  <span className="badge green">
                    {state.documents.length} sources
                  </span>
                </div>
                <div className="document-grid">
                  {state.documents.map((d) => (
                    <button
                      className="document-tile"
                      key={d.id}
                      onClick={() => readDocument(d.id)}
                    >
                      <DocumentThumb label={d.name} />
                      <div>
                        <h3>{d.name}</h3>
                        <p>Approved synthetic guide · §{d.section}</p>
                        <span className="link">
                          Read document
                          <ExternalLink size={13} />
                        </span>
                      </div>
                    </button>
                  ))}
                </div>
                <div className="section-title uploads-title">
                  <h2>Your application documents</h2>
                  <span className="muted">
                    Visible only in this demo session
                  </span>
                </div>
                {uploadArea}
                {state.uploads.map((u) => (
                  <div className="upload-row" key={u.id}>
                    <FileText size={22} />
                    <div>
                      <strong>{u.name}</strong>
                      <small>
                        Received {formatTime(u.created)} ·{" "}
                        {(u.size / 1024).toFixed(1)} KB · Not verified
                      </small>
                    </div>
                    <a
                      className="icon-button"
                      title={`Download ${u.name}`}
                      href={`/api/uploads/${u.id}`}
                    >
                      <Download size={18} />
                    </a>
                  </div>
                ))}
              </section>
            )}
            {view === "canvas" && (
              <div className="canvas-layout">
                <section
                  className="goal-canvas"
                  aria-label="Application goal canvas"
                >
                  <div className="canvas-source">
                    <CanvasNode
                      icon={Building2}
                      title="Company records"
                      status="Read"
                      done
                    >
                      <p>Profile and tax details matched</p>
                    </CanvasNode>
                    <CanvasNode
                      icon={BookOpen}
                      title="Approved guidance"
                      status="Source"
                      done
                    >
                      <p>Onboarding guide · §2.1</p>
                      <button
                        className="link"
                        onClick={() => readDocument("onboarding-guide")}
                      >
                        Read guide
                      </button>
                    </CanvasNode>
                  </div>
                  <div className="connector">
                    <ArrowRight />
                  </div>
                  <CanvasNode
                    icon={ClipboardList}
                    title="Application draft"
                    status="Saved"
                    done
                  >
                    <p>{app.entity}</p>
                    <dl>
                      <dt>Contact</dt>
                      <dd>{app.contactName}</dd>
                      <dt>Email</dt>
                      <dd>{app.email}</dd>
                    </dl>
                    <button
                      className="link"
                      onClick={() => setPanel("activity")}
                    >
                      Review changes
                    </button>
                  </CanvasNode>
                  <div className="connector">
                    <GitBranch />
                  </div>
                  <div className="canvas-needs">
                    <CanvasNode
                      icon={Paperclip}
                      title="Current registry extract"
                      status={app.registryReceived ? "Received" : "Needed"}
                      done={app.registryReceived}
                      selected={focus === "registry"}
                    >
                      <p>
                        {app.registryReceived
                          ? "Received, awaiting verification"
                          : "Upload a current company extract"}
                      </p>
                      <button
                        className="outline small"
                        onClick={() => {
                          setFocus("registry");
                          showUpload();
                        }}
                      >
                        <Upload size={14} />
                        Choose file
                      </button>
                    </CanvasNode>
                    <CanvasNode
                      icon={Pencil}
                      title="Declarations"
                      status={
                        app.declarationsConfirmed
                          ? "Confirmed"
                          : "Your confirmation"
                      }
                      done={app.declarationsConfirmed}
                    >
                      {declaration}
                    </CanvasNode>
                  </div>
                  <div className="canvas-final">
                    <CheckCheck size={19} />
                    <strong>
                      {stage ? "Review requested" : "Ready for review"}
                    </strong>
                    {review}
                  </div>
                  <button
                    className="link canvas-alternative"
                    onClick={() => navigate("application")}
                  >
                    <ClipboardCheck size={16} />
                    Show as checklist
                  </button>
                </section>
                <aside className="canvas-inspector">
                  <h2>
                    {stage
                      ? "Review requested"
                      : ready.canRequestReview
                        ? "Ready for review"
                        : "Your remaining decisions"}
                  </h2>
                  <DocumentThumb label="Company registry extract" />
                  <span
                    className={`badge ${app.registryReceived ? "green" : "amber"}`}
                  >
                    {app.registryReceived
                      ? "Received, unverified"
                      : "Current copy needed"}
                  </span>
                  <p>
                    {ready.canRequestReview
                      ? "Your extract is received and your declaration is confirmed. Human verification is still required."
                      : "The draft needs a current extract and your declaration confirmation before review."}
                  </p>
                  <button
                    className="link small"
                    onClick={() => readDocument("onboarding-guide")}
                  >
                    <BookOpen size={15} />
                    Onboarding guide · §2.1
                  </button>
                  {uploadArea}
                  {human}
                </aside>
              </div>
            )}
          </>
        )}
        <footer className="workspace-footer">
          <span>LoomAI concept · Synthetic data</span>
          <button onClick={() => setPanel("reset")}>
            <RefreshCw size={12} />
            Reset my demo
          </button>
          <span>
            {state.brain.configured
              ? state.brain.deploymentId
              : "Staging connection pending"}
          </span>
        </footer>
      </main>

      <section
        className={`command-deck ${busy ? "working" : ""}`}
        aria-label="AI workspace assistant"
      >
        <div className="command-status" aria-live="polite">
          <div>
            {busy ? (
              <LoaderCircle className="spin" size={17} />
            ) : (
              <Sparkles size={17} />
            )}
            <span>
              {busy
                ? "Your Brain is working. Saved changes stay visible."
                : last
                  ? last.answer
                  : "Tell me the outcome. Bring the right workspace into view."}
            </span>
          </div>
          <button
            className="link small"
            onClick={() => setPanel("conversation")}
          >
            <MessageSquare size={14} />
            {state.messages.length
              ? `${state.messages.length} conversation turns`
              : "Conversation"}
            <ChevronDown size={14} />
          </button>
        </div>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            ask(query);
          }}
        >
          <button
            type="button"
            className="icon-button"
            title="Add a current registry extract"
            onClick={showUpload}
          >
            <Paperclip size={20} />
          </button>
          <label className="sr-only" htmlFor="brain-command">
            Ask your Smart Brain
          </label>
          <input
            id="brain-command"
            ref={commandInput}
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Ask me to prepare, explain, compare or update..."
            maxLength={8000}
            disabled={busy}
          />
          {busy ? (
            <button
              type="button"
              className="stop-button"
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
              <Square size={15} />
              Stop waiting
            </button>
          ) : (
            <button
              className="send-button"
              type="submit"
              disabled={!query.trim()}
              aria-label="Send request to Smart Brain"
            >
              <Send size={18} />
            </button>
          )}
        </form>
        {!state.messages.length && (
          <div className="starter-commands">
            {prompts.map(([label, text]) => (
              <button key={label} disabled={busy} onClick={() => ask(text)}>
                {label}
                <ArrowUpRight size={12} />
              </button>
            ))}
          </div>
        )}
      </section>
      <input
        className="sr-only"
        aria-label="Upload registry extract"
        ref={fileInput}
        type="file"
        accept=".pdf,.txt,.md"
        onChange={(e) => upload(e.target.files[0])}
      />

      {(document || contact || confirmReview || panel) && (
        <div className="overlay" onClick={closeOverlay}>
          <section
            className={`dialog ${panel === "conversation" ? "conversation-dialog" : ""}`}
            role="dialog"
            aria-modal="true"
            aria-label={
              document?.name ||
              (contact
                ? "Edit contact"
                : confirmReview
                  ? "Confirm review request"
                  : "Workspace details")
            }
            onClick={(e) => e.stopPropagation()}
            onKeyDown={trapFocus}
          >
            <button
              className="icon-button close-dialog"
              autoFocus
              aria-label="Close panel"
              onClick={closeOverlay}
            >
              <X size={20} />
            </button>
            {document && (
              <>
                <div className="dialog-eyebrow">
                  <BookOpen size={16} />
                  Approved synthetic guide
                </div>
                <h2>{document.name}</h2>
                <pre className="document-content">{document.text}</pre>
              </>
            )}
            {contact && (
              <form
                onSubmit={async (e) => {
                  e.preventDefault();
                  const data = await mutate(
                    "/api/application/contact",
                    contact,
                  );
                  if (data) setContact(null);
                }}
              >
                <div className="dialog-eyebrow">
                  <Pencil size={16} />
                  Your draft
                </div>
                <h2>Edit operations contact</h2>
                <label>
                  Name
                  <input
                    required
                    maxLength={120}
                    value={contact.contactName}
                    onChange={(e) =>
                      setContact({ ...contact, contactName: e.target.value })
                    }
                  />
                </label>
                <label>
                  Email
                  <input
                    required
                    type="email"
                    value={contact.email}
                    onChange={(e) =>
                      setContact({ ...contact, email: e.target.value })
                    }
                  />
                </label>
                <button className="primary" disabled={Boolean(pending)}>
                  Save contact
                  <Check size={16} />
                </button>
              </form>
            )}
            {confirmReview && (
              <>
                <div className="dialog-eyebrow">
                  <ClipboardCheck size={16} />
                  Your decision
                </div>
                <h2>Request application review?</h2>
                <p>
                  This records an investor-services review request in the
                  synthetic demo. It does not sign documents, submit an
                  investment, send email or transfer funds.
                </p>
                <button
                  className="primary"
                  disabled={Boolean(pending)}
                  onClick={async () => {
                    const data = await mutate(
                      "/api/application/review",
                      { confirmed: true },
                      crypto.randomUUID(),
                    );
                    if (data) {
                      setConfirmReview(false);
                      setNotice(data.receipt.message);
                    }
                  }}
                >
                  Confirm review request
                  <CheckCircle2 size={16} />
                </button>
              </>
            )}
            {panel === "conversation" && (
              <>
                <div className="dialog-eyebrow">
                  <Sparkles size={16} />
                  Configured Smart Brain
                </div>
                <h2>Your conversation</h2>
                {state.messages.length ? (
                  <div className="conversation-messages">
                    {state.messages.map((m) => (
                      <article key={m.id}>
                        <div className="user-message">{m.query}</div>
                        <small>
                          {formatTime(m.at)}
                          {m.workspace && ` · Opened ${m.workspace.layout}`}
                        </small>
                        <div className="ai-message">{m.answer}</div>
                        {m.workspace && (
                          <button
                            className="link small"
                            onClick={() => {
                              navigate(m.workspace.layout);
                              closeOverlay();
                            }}
                          >
                            Open this workspace
                            <ArrowUpRight size={13} />
                          </button>
                        )}
                      </article>
                    ))}
                  </div>
                ) : (
                  <div className="empty-state">
                    <MessageSquare size={34} />
                    <h3>No AI requests yet</h3>
                    <p>
                      {state.brain.configured
                        ? "Ask your Brain to prepare the application or compare the guides."
                        : "The staging Brain must be connected before AI conversation is available."}
                    </p>
                  </div>
                )}
              </>
            )}
            {panel === "activity" && (
              <>
                <div className="dialog-eyebrow">
                  <Activity size={16} />
                  Actual saved changes
                </div>
                <h2>Application activity</h2>
                <p>
                  Revision {app.revision} · {app.id}
                </p>
                {app.activity.length ? (
                  <ol className="activity-list">
                    {app.activity.map((item) => (
                      <li key={item.id}>
                        <CheckCircle2 size={17} />
                        <div>
                          <strong>{item.label}</strong>
                          <small>{formatTime(item.at)}</small>
                        </div>
                      </li>
                    ))}
                  </ol>
                ) : (
                  <div className="empty-state">
                    <ClipboardList size={30} />
                    <p>No changes saved in this session yet.</p>
                  </div>
                )}
              </>
            )}
            {panel === "profile" && (
              <>
                <div className="dialog-eyebrow">
                  <Building2 size={16} />
                  Existing synthetic record
                </div>
                <h2>Company profile</h2>
                <dl className="draft-fields">
                  {Object.entries(state.profile)
                    .filter(([, v]) => typeof v === "string")
                    .map(([k, v]) => (
                      <div key={k}>
                        <dt>{k}</dt>
                        <dd>{v}</dd>
                      </div>
                    ))}
                </dl>
              </>
            )}
            {panel === "note" && (
              <>
                <div className="dialog-eyebrow">
                  <Mail size={16} />
                  Not sent
                </div>
                <h2>Prepare a note for your adviser</h2>
                <NoteComposer />
              </>
            )}
            {panel === "reset" && (
              <>
                <h2>Reset your demo application?</h2>
                <p>
                  This clears only this browser session's application, uploads
                  and local conversation display. The separate Brain's
                  historical conversation is not deleted.
                </p>
                <button
                  className="primary"
                  disabled={busy || Boolean(pending)}
                  onClick={async () => {
                    const data = await mutate("/api/application/reset", {
                      confirmed: true,
                    });
                    if (data) {
                      closeOverlay();
                      navigate("application");
                    }
                  }}
                >
                  Reset my application
                  <RefreshCw size={16} />
                </button>
              </>
            )}
          </section>
        </div>
      )}
    </div>
  );
}

function DocumentThumb({ label, small = false }) {
  return (
    <div
      className={`document-thumb ${small ? "small-thumb" : ""}`}
      aria-hidden="true"
    >
      <strong>ALDER</strong>
      <span>{label}</span>
      <div className="paper-lines">
        <i />
        <i />
        <i />
        <i />
      </div>
      <small>SYNTHETIC</small>
    </div>
  );
}
function Readiness({ sections }) {
  return (
    <ul className="readiness-list">
      {sections.map((s) => (
        <li key={s.id}>
          {s.ready ? (
            <CheckCircle2 className="green-icon" size={17} />
          ) : (
            <TriangleAlert className="amber-icon" size={17} />
          )}
          <div>
            <span>{s.label}</span>
            {s.note && <small>{s.note}</small>}
          </div>
        </li>
      ))}
    </ul>
  );
}
function CanvasNode({ icon: Icon, title, status, done, selected, children }) {
  return (
    <article
      className={`canvas-node ${done ? "complete" : "needs-input"} ${selected ? "selected-node" : ""}`}
    >
      <header>
        <Icon size={19} />
        <strong>{title}</strong>
        <span className={`badge ${done ? "green" : "amber"}`}>{status}</span>
      </header>
      {children}
    </article>
  );
}
function NoteComposer() {
  const id = useId();
  const [text, setText] = useState(
    "Please help us review the liquidity terms and confirm the onboarding requirements for both funds.",
  );
  const [reviewing, setReviewing] = useState(false),
    [copied, setCopied] = useState(false);
  return (
    <>
      <label className="sr-only" htmlFor={id}>
        Draft note to adviser
      </label>
      <textarea
        id={id}
        value={text}
        onChange={(e) => {
          setText(e.target.value);
          setReviewing(false);
        }}
        rows={5}
      />
      <small className="muted">Draft only · Not sent</small>
      {reviewing && (
        <div className="note-review">
          <strong>Your note</strong>
          <p>{text}</p>
          <small>No adviser has been contacted.</small>
        </div>
      )}
      <div className="note-actions">
        <button
          className="primary"
          disabled={!text.trim()}
          onClick={() => setReviewing(true)}
        >
          Review message
          <ArrowRight size={15} />
        </button>
        {reviewing && (
          <button
            className="outline"
            onClick={async () => {
              await navigator.clipboard.writeText(text);
              setCopied(true);
            }}
          >
            {copied ? "Copied" : "Copy"}
          </button>
        )}
      </div>
    </>
  );
}
function ContactEditor({ application, disabled, onSave }) {
  const [values, setValues] = useState({
    contactName: application.contactName,
    email: application.email,
  });
  useEffect(
    () =>
      setValues({
        contactName: application.contactName,
        email: application.email,
      }),
    [application.contactName, application.email],
  );
  return (
    <form
      className="inline-contact"
      onSubmit={(e) => {
        e.preventDefault();
        onSave(values);
      }}
    >
      <h3>Operations contact</h3>
      <label>
        Name
        <input
          required
          maxLength={120}
          value={values.contactName}
          onChange={(e) =>
            setValues({ ...values, contactName: e.target.value })
          }
        />
      </label>
      <label>
        Email
        <input
          type="email"
          required
          value={values.email}
          onChange={(e) => setValues({ ...values, email: e.target.value })}
        />
      </label>
      <button className="outline" disabled={disabled}>
        <Check size={15} />
        Save contact
      </button>
    </form>
  );
}
function formatTime(value) {
  return new Date(value).toLocaleTimeString("en-GB", {
    hour: "2-digit",
    minute: "2-digit",
  });
}

createRoot(document.getElementById("root")).render(<App />);
