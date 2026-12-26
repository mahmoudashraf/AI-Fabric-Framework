import { ExternalLink, RefreshCw, ShieldCheck, Square, X } from "lucide-react";
import type { MaxModeController } from "@/hooks/useMaxModeController";

export function SpecialistBar({ controller }: { controller: MaxModeController }) {
  const session = controller.specialist;
  if (!session?.enabled) return null;
  const { active, notice, busy, approved, reviewPath, canReview, retry } = session;
  if (!active && !notice && !reviewPath && !canReview) return null;
  const last = active?.assignments[active.assignments.length - 1];
  const command = "inline-flex items-center gap-1 text-primary font-medium disabled:opacity-50";
  return (
    <div data-mxw-specialist className="flex max-h-40 flex-wrap items-center gap-2 overflow-auto rounded-md border bg-white px-3 py-2 text-sm dark:bg-gray-950">
      <div role="status" className="min-w-0 flex-1 break-words">
        {notice || (active ? (active.questions.join(" ") || (active.resumable ? "Paused" :
          last ? (last.execution === "EXTERNAL" ? "External" : "Internal") + " specialist: " + last.profile
            : "Manager reviewing request")) : approved ? "Approved. Ready to send." :
          reviewPath ? "Awaiting approval" : "Internal specialists")}
      </div>
      {retry && <button className={command} type="button" disabled={busy} onClick={retry}>
        <RefreshCw size={15} /> Retry
      </button>}
      {canReview && <button type="button" className={command} onClick={session.review}>
        <ShieldCheck size={16} /> Review external access
      </button>}
      {reviewPath && !retry && <>
        {!approved && <a className={command} href={reviewPath} target="_blank" rel="noopener noreferrer">
          Open review <ExternalLink size={15} />
        </a>}
        <button type="button" title="Discard approval" aria-label="Discard approval" className={command}
          disabled={busy} onClick={session.discard}><X size={16} /></button>
      </>}
      {active && !retry && <>
        {active.resumable && !active.needsInput && <button type="button" className={command}
          disabled={busy} onClick={session.resume}>Resume</button>}
        <button type="button" className={command} disabled={busy} onClick={session.cancel}>
          <Square size={13} /> Cancel
        </button>
      </>}
    </div>
  );
}
