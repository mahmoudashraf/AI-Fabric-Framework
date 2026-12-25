import { useEffect, useState } from "react";
import { Headphones, Loader2, MessageCircle, Send, Sparkles, UserRound, X, Zap } from "lucide-react";

import { MessageList } from "@/components/Chat/MessageList";
import { CurrentPageAttachmentControl } from "@/components/Chat/CurrentPageAttachmentControl";
import { AssistantBrandMark } from "@/components/AssistantBrandMark";
import type { MaxModeMode } from "@/constants";
import { SpecialistBar } from "./Chat/SpecialistBar";
import type { MaxModeController } from "@/hooks/useMaxModeController";
import { Button } from "@/ui/button";
import { ConversationHandoverDialog } from "@/components/Handover/ConversationHandoverDialog";
import { ConversationHandoverStatusBar } from "@/components/Handover/ConversationHandoverStatusBar";
import { getWidgetConfig } from "@/config";

function defaultModeLabel(mode: MaxModeMode) {
  switch (mode) {
    case "cart_assistant":
    case "executor":
      return "Account & Order Assistant";
    case "navigator_deep":
    case "thinker_deep":
    case "navigator":
    default:
      return "Shopping Assistant";
  }
}

function positionLabel(position: string) {
  switch (position) {
    case "catalog":
      return "shopping page";
    case "search":
      return "search page";
    case "cart":
      return "account/order page";
    default:
      return "landing page";
  }
}

export function CompanionDock({
  controller,
  onOpenMax,
  contextLabel,
  modeLabel,
  placeholder,
  emptyMessage,
}: {
  controller: MaxModeController;
  onOpenMax: () => void;
  contextLabel?: string;
  modeLabel?: string;
  placeholder?: string;
  emptyMessage?: string;
}) {
  const [expanded, setExpanded] = useState(false);
  const nonAiAttachments = controller.attachedItems.filter((item) => item.type !== "ai-search");
  const hasAiSearch = Boolean(controller.attachedItems.find((item) => item.type === "ai-search"));
  const aiSearchCategory =
    (controller.attachedItems.find((item) => item.type === "ai-search")?.data?.category as string | undefined) || null;
  const handoverConfig = getWidgetConfig().apiConfig.conversationHandover;

  useEffect(() => {
    if (controller.isInputFocused) {
      setExpanded(true);
    }
  }, [controller.isInputFocused]);

  const submit = () => {
    if (!controller.chatQuery.trim() || controller.oldConversationLocked || controller.isLoading || (controller.specialist?.enabled && !controller.specialist.canSend)) {
      return;
    }
    setExpanded(true);
    void controller.handleChatQuery();
  };

  return (
    <section
      aria-label={controller.assistantLabel}
      className="max-mode-companion-dock fixed z-[2147483645] -translate-x-1/2 pointer-events-auto text-gray-950 dark:text-gray-100"
    >
      {expanded && (
        <div data-mxw-dock-conversation className="mb-0 flex min-h-0 flex-col overflow-hidden rounded-t-[1.35rem] border border-[hsl(var(--mxw-primary,221.2_83.2%_53.3%)/0.2)] bg-white/98 shadow-[0_24px_72px_rgba(15,23,42,0.18)] ring-1 ring-white/80 dark:border-gray-700 dark:bg-gray-950">
          <div className="flex flex-shrink-0 items-center justify-between gap-4 border-b border-gray-200/80 bg-[hsl(var(--mxw-primary,221.2_83.2%_53.3%)/0.05)] px-5 py-4 dark:border-gray-800 dark:bg-gray-950">
            <div className="flex min-w-0 items-center gap-3">
              <span className="flex h-10 w-10 flex-shrink-0 items-center justify-center rounded-2xl bg-[hsl(var(--mxw-primary,221.2_83.2%_53.3%)/0.1)] text-primary ring-1 ring-[hsl(var(--mxw-primary,221.2_83.2%_53.3%)/0.2)]">
                <AssistantBrandMark
                  logoUrl={getWidgetConfig().theme?.logoUrl}
                  fallbackIcon={MessageCircle}
                  className="h-7 w-7"
                />
              </span>
              <div className="min-w-0">
                <h2 className="truncate text-base font-bold text-gray-950 dark:text-white">{controller.assistantLabel}</h2>
                <p className="truncate text-xs font-medium text-gray-500 dark:text-gray-400">
                  {contextLabel?.trim() || "Shopping context is active on this page"}
                </p>
              </div>
            </div>
            <div className="flex items-center gap-2">
              {controller.handoverEnabled && (
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={controller.openHandover}
                  disabled={controller.isHandoverBusy}
                  aria-label={controller.conversationControlState === "AI_ACTIVE" ? "Talk to a person" : "Human support"}
                  className="rounded-full border-emerald-200 bg-white text-emerald-800 hover:bg-emerald-50"
                >
                  {controller.conversationControlState === "HUMAN_ACTIVE" ? <UserRound className="mr-1.5 h-4 w-4" /> : <Headphones className="mr-1.5 h-4 w-4" />}
                  <span className="hidden sm:inline">{controller.conversationControlState === "AI_ACTIVE" ? "Talk to a person" : "Human support"}</span>
                </Button>
              )}
              <button
                type="button"
                onClick={() => setExpanded(false)}
                className="flex h-9 w-9 flex-shrink-0 items-center justify-center rounded-xl text-gray-500 transition hover:bg-white hover:text-gray-950 dark:hover:bg-gray-800 dark:hover:text-white"
                aria-label="Minimize assistant"
              >
                <X className="h-5 w-5" />
              </button>
            </div>
          </div>

          <div className="h-[min(46vh,28rem)] min-h-0 overflow-hidden bg-white dark:bg-gray-950">
            {controller.chatMessages.length === 0 && !controller.isLoading ? (
              <div className="flex h-full min-h-0 flex-col items-center justify-center px-6 text-center">
                <div className="mb-4 flex h-14 w-14 items-center justify-center rounded-2xl border border-gray-200 text-gray-400 shadow-sm dark:border-gray-800">
                  <MessageCircle className="h-7 w-7" />
                </div>
                <p className="text-lg font-semibold text-gray-700 dark:text-gray-200">Start a conversation below</p>
                <p className="mt-2 max-w-xl text-sm text-gray-500 dark:text-gray-400">
                  {emptyMessage?.trim() || "Ask about products, policies, collections, cart decisions, or what fits this page."}
                </p>
              </div>
            ) : (
              <MessageList
                containerClassName="h-full overflow-y-auto px-4 py-5"
                messages={controller.chatMessages}
                latestMessageRef={controller.latestMessageRef}
                messagesEndRef={controller.messagesEndRef}
                isLoading={controller.isLoading}
                nextStepsEnabled={controller.conversationControlState === "AI_ACTIVE"}
                getAiStyles={controller.getResultStyles}
                isPanelVisible={controller.isPanelVisible}
                attachedItems={controller.attachedItems}
                confirmationStatus={controller.confirmationStatus as Record<string, "confirmed" | "rejected">}
                expandedActions={controller.expandedActions}
                debugEnabled={controller.debugEnabled}
                onOpenDebug={controller.openDebugInspector}
                onResendAction={(fullMessage) => {
                  void controller.resendChatQuery(fullMessage);
                }}
                onReattachItem={controller.reattachItemWithToast}
                onOpenSourcesMobile={controller.openSourcesMobile}
                onOpenSourcesDesktop={controller.openSourcesDesktop}
                onConfirm={(messageId, confirmed, message) => controller.handleConfirmation(messageId, confirmed, message)}
                onExpandActionResults={controller.expandActionResults}
                isItemAttached={controller.isItemAttached}
                onAttachActionResultItem={controller.handleAttachActionResultItem}
                onNextStepClick={(query) => {
                  void controller.resendChatQuery(query);
                }}
                onPresentationAsk={controller.handleActionPresentationAsk}
                onAttachPresentationResult={controller.handleAttachPresentationResult}
                onDetachPresentationResult={controller.handleDetachPresentationResult}
                isPresentationResultAttached={controller.isPresentationResultAttached}
                onCustomerAccountConnect={controller.connectCustomerAccount}
                onClarificationSubmit={controller.handleClarificationSubmit}
              />
            )}
          </div>

        </div>
      )}

      {controller.currentPageAttachmentEnabled && (
        <div
          className="pointer-events-auto mb-2 flex min-w-0 items-center"
          data-max-mode-current-page-toolbar
        >
          <div className="max-w-full rounded-xl border border-blue-200 bg-white p-1 shadow-[0_10px_30px_rgba(15,23,42,0.14)] dark:border-gray-700 dark:bg-gray-950">
            <CurrentPageAttachmentControl
              attachments={controller.currentPageAttachments}
              attachment={controller.currentPageAttachment}
              isCapturing={controller.isCapturingCurrentPage}
              maxChars={controller.currentPageAttachmentMaxChars}
              maxPages={controller.currentPageAttachmentMaxPages}
              maxTotalChars={controller.currentPageAttachmentMaxTotalChars}
              totalChars={controller.currentPageAttachmentTotalChars}
              canAttach={controller.canAttachCurrentPage}
              onAttach={() => void controller.attachCurrentPage()}
              onRemove={controller.removeCurrentPageAttachment}
            />
          </div>
        </div>
      )}

      <div
        className="flex-shrink-0 rounded-[1.5rem] border-2 border-blue-600 bg-white p-2 shadow-[0_22px_64px_rgba(37,99,235,0.22)] dark:bg-gray-950"
        data-max-mode-companion-input-shell
      >
        {controller.handoverEnabled && (
          <ConversationHandoverStatusBar
            state={controller.conversationControlState}
            handoverStatus={controller.conversationControl?.handoverStatus}
            displayName={controller.conversationControl?.safeHumanDisplayName}
            canCancel={handoverConfig?.userCanCancelPending === true}
            canResume={handoverConfig?.userCanResumeAi === true}
            busy={controller.isHandoverBusy}
            onOpen={controller.openHandover}
            onCancel={() => void controller.cancelHandover()}
            onRetry={() => void controller.retryHandover()}
            onResume={() => void controller.resumeAi()}
          />
        )}
        {expanded && (
          <div className="mb-2 flex flex-wrap justify-end gap-2 px-2">
            <span className="inline-flex items-center gap-1 rounded-full bg-gray-100 px-3 py-1 text-xs font-bold text-gray-700 dark:bg-gray-800 dark:text-gray-200">
              <Sparkles className="h-3 w-3" />
              {modeLabel?.trim() || defaultModeLabel(controller.currentMode)}
            </span>
            <span className="rounded-full bg-gray-100 px-3 py-1 text-xs font-bold text-gray-700 dark:bg-gray-800 dark:text-gray-200">
              Assist
            </span>
            <span data-mxw-position-label className="rounded-full bg-green-700 px-3 py-1 text-xs font-bold text-white">
              {positionLabel(controller.currentPosition)}
            </span>
          </div>
        )}

        <SpecialistBar controller={controller} />
        <div className="flex items-end gap-2">
          <textarea
            data-mxw-composer-input
            ref={controller.chatInputRef}
            data-max-mode-autofocus="false"
            rows={1}
            value={controller.chatQuery}
            disabled={controller.oldConversationLocked || controller.conversationControlState === "AI_RESUME_PENDING"}
            aria-label={`Ask ${controller.assistantLabel}`}
            placeholder={
              controller.oldConversationLocked
                ? "This conversation is locked..."
                : controller.conversationControlState === "HUMAN_PENDING"
                  ? "Message while you wait for human support..."
                  : controller.conversationControlState === "HUMAN_ACTIVE"
                    ? "Message human support..."
                    : controller.conversationControlState === "AI_RESUME_PENDING"
                      ? "Returning this conversation to AI..."
                : controller.searchCategory || hasAiSearch
                  ? "Type your search query..."
                  : nonAiAttachments.length > 0
                    ? `Ask about ${nonAiAttachments.length} item${nonAiAttachments.length === 1 ? "" : "s"}...`
                    : placeholder?.trim() || "Ask me anything..."
            }
            onFocus={() => {
              setExpanded(true);
              controller.setIsInputFocused(true);
            }}
            onBlur={() => controller.setIsInputFocused(false)}
            onChange={(event) => controller.setChatQuery(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === "Enter" && !event.shiftKey) {
                event.preventDefault();
                submit();
              }
            }}
            className="min-h-14 min-w-0 flex-1 resize-none rounded-[1.15rem] border border-gray-200 bg-white px-4 py-4 text-base leading-relaxed text-gray-800 shadow-inner outline-none placeholder:text-gray-500 disabled:cursor-not-allowed disabled:opacity-60 dark:border-gray-800 dark:bg-gray-900 dark:text-gray-100"
            style={{
              fontFamily:
                '-apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif',
            }}
          />
          <div className="flex flex-shrink-0 items-center gap-2 pb-1">
            <Button
              data-mxw-open-max
              type="button"
              onClick={onOpenMax}
              className="h-12 rounded-2xl border border-fuchsia-300 bg-fuchsia-50 px-4 text-sm font-extrabold text-fuchsia-700 shadow-sm hover:bg-fuchsia-100 dark:border-fuchsia-700 dark:bg-fuchsia-950/50 dark:text-fuchsia-200"
              title="Open Max Mode"
            >
              <Zap className="mr-1.5 h-4 w-4" />
              MAX
            </Button>
            <Button
              data-mxw-send
              type="button"
              onClick={submit}
              disabled={controller.isLoading || !controller.chatQuery.trim() || controller.oldConversationLocked
                || (controller.specialist?.enabled && !controller.specialist.canSend)}
              aria-label={controller.isLoading ? "Sending message" : "Send message"}
              className="h-12 w-12 rounded-2xl bg-blue-600 text-white shadow-lg hover:bg-blue-700 disabled:cursor-not-allowed disabled:opacity-50"
              title="Send message"
            >
              {controller.isLoading ? <Loader2 className="h-5 w-5 animate-spin" /> : <Send className="h-5 w-5" />}
            </Button>
          </div>
        </div>

        {(controller.searchCategory || aiSearchCategory) && (
          <div className="mt-1 px-3 text-xs font-semibold text-blue-700 dark:text-blue-300">
            Search context: {controller.searchCategory || aiSearchCategory}
          </div>
        )}
      </div>

      {controller.handoverEnabled && (
        <ConversationHandoverDialog
          open={controller.isHandoverDialogOpen}
          onOpenChange={controller.setIsHandoverDialogOpen}
          state={controller.conversationControlState}
          handoverStatus={controller.conversationControl?.handoverStatus}
          displayName={controller.conversationControl?.safeHumanDisplayName}
          fields={controller.handoverIntakeSchema?.fields || handoverConfig?.intake?.fields || []}
          anonymousAllowed={controller.handoverIntakeSchema?.anonymousAllowed ?? handoverConfig?.intake?.anonymousAllowed !== false}
          canCancel={handoverConfig?.userCanCancelPending === true}
          canResume={handoverConfig?.userCanResumeAi === true}
          busy={controller.isHandoverBusy}
          onSubmit={(values, consentedFields, anonymous) => void controller.submitHandover(values, consentedFields, anonymous)}
          onCancel={() => void controller.cancelHandover()}
          onRetry={() => void controller.retryHandover()}
          onResume={() => void controller.resumeAi()}
        />
      )}
    </section>
  );
}
