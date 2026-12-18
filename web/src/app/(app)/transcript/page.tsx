"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { useTranscript } from "@/hooks/useTranscript";
import { useDialect } from "@/hooks/useSettings";
import { useClipboard } from "@/hooks/useClipboard";
import { db } from "@/lib/db";
import { setDialect, DIALECTS, type Dialect } from "@/lib/db/settings";
import { useI18n } from "@/hooks/useI18n";
import { GlassCard } from "@/components/ui/GlassCard";
import { ErrorBanner } from "@/components/ui/ErrorBanner";
import { OracleMic } from "@/components/ui/OracleMic";
import { VocabularyChip } from "@/components/ui/VocabularyChip";
import { GlassButton } from "@/components/ui/GlassButton";
import { WordDetailsSheet } from "@/components/ui/WordDetailsSheet";
import { Snackbar } from "@/components/ui/Snackbar";
import { AudioWaveform } from "@/components/ui/AudioWaveform";
import { GlassTextField } from "@/components/ui/GlassTextField";
import type { TKey } from "@/lib/i18n";
import { BookmarkAddIcon, ContentCopyIcon, EditIcon, MicIcon, StopIcon, VolumeUpIcon } from "@/components/icons";
import { tts } from "@/lib/speech/tts";

const EXAMPLE_SENTENCE = "Ich hätte gern einen Kaffee.";

export default function TranscriptPage() {
  const { t } = useI18n();
  const {
    state,
    isBusy,
    speechSupported,
    submitTypedText,
    startListening,
    stopListening,
    cancelPendingStart,
    saveToVocabulary,
    interrogateWord,
    saveWordDetails,
    dismissWordDetails,
    dismissWordDetailError,
  } = useTranscript();

  // One scalar, not the whole settings hook: this page reads nothing else, and
  // useSettings would drag the full vocabulary and transcript tables into every
  // re-render of a screen that is live while the microphone is open.
  const selectedDialect = useDialect();
  const saveDialect = (dialect: Dialect) => void setDialect(db, dialect);

  const [snackbar, setSnackbar] = useState<string | null>(null);
  const [snackbarVariant, setSnackbarVariant] = useState<"default" | "error">("default");
  const snackbarTimer = useRef<number | null>(null);

  const { copy: copyText, feedback: copyFeedback } = useClipboard();

  useEffect(() => {
    if (copyFeedback) {
      showSnackbar(copyFeedback.message, copyFeedback.variant);
    }
  }, [copyFeedback]);

  // The timer outlives the component that set it; a state-set after unmount is
  // a no-op in React 19, but the timeout itself would still fire.
  useEffect(
    () => () => {
      if (snackbarTimer.current !== null) window.clearTimeout(snackbarTimer.current);
    },
    []
  );

  const [recordingSeconds, setRecordingSeconds] = useState(0);
  const [inputMode, setInputMode] = useState<InputMode>("speak");
  const [typedText, setTypedText] = useState("");
  const typedInput = useRef<HTMLInputElement | null>(null);
  /**
   * Keeps the typed sentence until it has been translated (NF-004). Clearing on
   * submit lost the learner's only copy when the request failed. The field is
   * disabled while busy, and the functional update still refuses to clear text
   * that has changed since submission.
   */
  const submitTyped = useCallback((text: string) => {
    void submitTypedText(text).then((ok) => {
      if (ok) setTypedText((current) => (current === text ? "" : current));
    });
  }, [submitTypedText]);
  const focusExample = useRef(false);
  const attachTypedInput = useCallback((input: HTMLInputElement | null) => {
    typedInput.current = input;
    if (input && focusExample.current) {
      focusExample.current = false;
      input.focus();
    }
  }, []);

  useEffect(() => {
    if (!state.isListening) return;
    setRecordingSeconds(0);
    const timer = window.setInterval(
      () => setRecordingSeconds((seconds) => seconds + 1),
      1_000
    );
    return () => window.clearInterval(timer);
  }, [state.isListening]);
  const duration = `${Math.floor(recordingSeconds / 60)}:${String(
    recordingSeconds % 60
  ).padStart(2, "0")}`;

  const showSnackbar = (message: string, variant: "default" | "error" = "default") => {
    setSnackbar(message);
    setSnackbarVariant(variant);
    if (snackbarTimer.current !== null) window.clearTimeout(snackbarTimer.current);
    snackbarTimer.current = window.setTimeout(() => setSnackbar(null), 3_000);
  };

  useEffect(() => {
    if (state.wordDetailError) {
      showSnackbar(state.wordDetailError, "error");
      dismissWordDetailError(state.wordDetailError);
    }
  }, [state.wordDetailError, dismissWordDetailError]);

  const changeInputMode = (mode: InputMode) => {
    if (mode === "type") cancelPendingStart();
    setInputMode(mode);
  };

  const hasTranscript = state.partialText.length > 0 || state.finalText.length > 0;
  const isEmpty = !hasTranscript && !state.isListening && !state.isTranslating && !state.errorState;
  const hasResult = state.translation.length > 0;

  const statusLabel = state.isTranslating
    ? t("transcript.transcribing")
    : state.isListening
      ? t("transcript.listening")
      : t("transcript.hint");

  // Awaited: the snackbar reports a committed write, not an intention.
  const onSave = () => {
    void saveToVocabulary(state.finalText, state.translation).then((saved) => {
      if (saved) showSnackbar(t("transcript.saved"));
    });
  };

  const onCopy = () => {
    void copyText(state.translation);
  };

  if (isEmpty) {
    return (
      <div className="flex min-h-0 flex-1 flex-col overflow-y-auto">
        <div className="mx-auto my-auto grid w-full max-w-[var(--container-workspace)] gap-5 px-[var(--gutter)] py-6 sm:py-10 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.05fr)] lg:gap-x-12">
          <div className="self-end lg:col-start-1 lg:row-start-1">
            <h2 className="max-w-[17ch] text-balance text-headline-large text-on-surface">
              {t("transcript.emptyTitle")}
            </h2>
            <p className="mt-3 max-w-[42ch] text-pretty text-body-large text-on-surface-variant">
              {t("transcript.emptyBody")}
            </p>
          </div>

          <section aria-label={t("transcript.inputMode")} className="glass-surface accent-panel min-w-0 p-4 sm:p-6 lg:col-start-2 lg:row-span-2 lg:row-start-1">
            {speechSupported && (
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-outline-variant/50 pb-4 sm:gap-3">
                <InputModeSwitch mode={inputMode} onChange={changeInputMode} t={t} />
                {inputMode === "speak" && <DialectChip selected={selectedDialect} onSelect={saveDialect} t={t} />}
              </div>
            )}
            {speechSupported && inputMode === "speak" ? (
              <div className="flex flex-col items-center py-4 sm:py-7">
                <OracleMic
                  icon={<MicIcon className="size-full" />}
                  label={t("transcript.startRecording")}
                  isListening={false}
                  isBusy={isBusy}
                  onClick={() => void startListening()}
                />
                <p className="mt-1 text-label-large text-on-surface-variant">{t("transcript.hint")}</p>
              </div>
            ) : (
              <div>
                {!speechSupported && <p className="text-body-medium text-on-surface-variant">{t("speech.unavailableBody")}</p>}
                <TypedInput text={typedText} onChange={setTypedText} onSubmit={submitTyped} isBusy={isBusy} inputRef={attachTypedInput} t={t} />
              </div>
            )}
          </section>

          <div className="self-start rounded-2xl border border-outline-variant/55 bg-surface-container-low px-4 py-3.5 lg:col-start-1 lg:row-start-2">
            <p lang="de" className="text-title-medium text-on-surface">{EXAMPLE_SENTENCE}</p>
            <p className="mt-0.5 text-body-medium text-on-surface-variant">{t("transcript.exampleTranslation")}</p>
            <button
              type="button"
              onClick={() => {
                if (typedInput.current) typedInput.current.focus();
                else focusExample.current = true;
                changeInputMode("type");
                setTypedText(EXAMPLE_SENTENCE);
              }}
              className="mt-1 inline-flex min-h-11 items-center gap-2 rounded-lg text-label-large text-azure-glow hover:underline focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-azure-glow"
            >
              <EditIcon className="size-4" />
              {t("transcript.useExample")}
            </button>
          </div>
        </div>

        <Snackbar message={snackbar} variant={snackbarVariant} onDismiss={() => setSnackbar(null)} />
        <WordDetailsSheet
          details={state.wordDetails}
          tappedWord={state.wordDetailsFor}
          onDismiss={dismissWordDetails}
          onSave={(details) => {
            // The sheet closes at once; the confirmation waits for the commit.
            dismissWordDetails();
            void saveWordDetails(details).then((saved) => {
              if (saved) showSnackbar(t("transcript.saved"));
            });
          }}
        />
      </div>
    );
  }

  return (
    <div
      className={`mx-auto flex h-full min-h-0 w-full flex-col gap-[var(--space-5)] overflow-y-auto px-[var(--gutter)] py-[var(--space-6)] ${
        hasResult
          ? "max-w-[var(--container-wide)]"
          : "max-w-[var(--container-workspace)]"
      }`}
    >
      <div className="flex justify-center">
        <DialectChip selected={selectedDialect} onSelect={saveDialect} t={t} />
      </div>

      <div
        className={`grid min-h-0 items-start gap-[var(--space-6)] ${
          hasResult ? "lg:grid-cols-[minmax(0,1.1fr)_minmax(0,1fr)]" : "grid-cols-1"
        }`}
      >
      <div className="flex min-w-0 flex-col gap-[var(--space-5)]">
      <GlassCard
        contentPadding="p-8"
        className={`min-h-[180px] shadow-lg shadow-azure-glow/10 ${
          hasTranscript ? "" : "flex items-center justify-center"
        }`}
      >
        {/* Not a live region. While listening this text is the interim recognition
            result, which changes several times a second — as a live region it made
            a screen reader read the sentence out word by word, over its own status
            messages. The announcement belongs on the finished utterance: see the
            visually hidden region below the copy controls. */}
        <div className="flex w-full items-start gap-3">
          <p
            lang={hasTranscript ? "de" : undefined}
            className={`min-w-0 flex-1 leading-relaxed ${
              hasTranscript
                ? "text-headline-small text-on-surface"
                : "max-w-md text-center text-body-large text-on-surface-variant"
            }`}
          >
            {hasTranscript
              ? state.isListening
                ? state.partialText
                : state.finalText || state.partialText
              : t("transcript.placeholder")}
          </p>

          {state.finalText.length > 0 && !state.isListening && (
            <div className="flex items-center gap-1 shrink-0">
              <button
                type="button"
                onClick={() => tts.speak(state.finalText)}
                aria-label={t("action.speak")}
                className="press-scale rounded-full p-2 text-azure-glow hover:bg-azure-glow/10 transition-colors focus-visible:outline-2 focus-visible:outline-azure-glow"
              >
                <VolumeUpIcon className="size-5" />
              </button>
              <button
                type="button"
                onClick={() => void copyText(state.finalText)}
                aria-label={t("action.copy")}
                className="press-scale rounded-full p-2 text-on-surface-variant transition-opacity hover:opacity-70 focus-visible:outline-2 focus-visible:outline-azure-glow"
              >
                <ContentCopyIcon className="size-5" />
              </button>
            </div>
          )}
        </div>

        {/* Announced once, when the utterance is final. The Compose screen posts
            the same thing through announceForAccessibility. */}
        <p className="sr-only" role="status" aria-live="polite">
          {state.finalText}
        </p>

        {state.isListening && (
          <div className="mt-4">
            <AudioWaveform getLevel={() => state.rmsLevel} isActive className="h-10 w-full" />
            <div className="mt-2 flex items-center gap-2">
              <span className="size-2 animate-pulse rounded-full bg-azure-glow" />
              <span className="text-label-large text-azure-glow">{t("transcript.listening")}</span>
              <span className="text-label-medium text-on-surface-variant">{duration}</span>
            </div>
          </div>
        )}
      </GlassCard>

      <div className="flex flex-1 flex-col items-center justify-center pb-6">
        <ErrorBanner message={state.errorState} />

        {speechSupported && (
          <InputModeSwitch
            mode={inputMode}
            onChange={changeInputMode}
            // Typing mid-recording would hide the mic, the only stop control,
            // while recognition carried on.
            disabled={state.isListening}
            className="mb-4"
            compact
            t={t}
          />
        )}

        {inputMode === "speak" && speechSupported ? (
          <OracleMic
            icon={state.isListening ? <StopIcon className="size-full" /> : <MicIcon className="size-full" />}
            label={
              state.isListening ? t("transcript.stopRecording") : t("transcript.startRecording")
            }
            isListening={state.isListening}
            isBusy={isBusy}
            onClick={state.isListening ? stopListening : () => void startListening()}
          />
        ) : (
          <TypedInput text={typedText} onChange={setTypedText} onSubmit={submitTyped} isBusy={isBusy} t={t} />
        )}

        {(state.isListening || isBusy) && (
          <p
            className={`mt-6 flex items-center gap-2.5 text-base font-semibold tracking-wide transition-colors ${
              state.isListening ? "text-azure-glow" : "text-on-surface-muted"
            }`}
          >
            <span
              aria-hidden="true"
              className={`size-2 shrink-0 rounded-full transition-colors ${
                state.isListening
                  ? "animate-pulse bg-azure-glow"
                  : "bg-on-surface-variant/60"
              }`}
            />
            {statusLabel}
          </p>
        )}
      </div>

      {/* Grammar Spotlight Section */}
      {hasResult && state.grammarNotes.length > 0 && (
          <div className="space-y-3">
              <h2 className="eyebrow pl-1">
                  {t("transcript.grammarSpotlight")}
              </h2>
              <ul className="flex flex-col gap-3">
                  {state.grammarNotes.map((note, i) => (
                      <li key={i} className="glass-surface p-4">
                          <div className="flex flex-wrap items-center gap-2">
                              <span className="rounded-[var(--radius-xs)] bg-secondary-container px-2 py-0.5 text-label-small text-on-secondary-container">
                                  {note.case}
                              </span>
                              <span lang="de" className="text-title-medium text-on-surface">{note.phrase}</span>
                          </div>
                          {note.explanation && (
                              <p className="mt-2 text-body-medium text-on-surface-variant">
                                  {note.explanation}
                              </p>
                          )}
                      </li>
                  ))}
              </ul>
          </div>
      )}
      </div>

        {hasResult && (
          <aside className="mt-0 w-full min-w-0">
            <div className="flex w-full items-center justify-between">
              <h2 className="eyebrow">
                {t("transcript.translation")}
              </h2>
              <button
                type="button"
                onClick={onCopy}
                aria-label={t("action.copy")}
                className="press-scale rounded-full p-2 text-on-surface-variant transition-opacity hover:opacity-70"
              >
                <ContentCopyIcon className="size-5" />
              </button>
            </div>

            <div className="glass-surface mt-4 p-6">
              <p className="text-base leading-relaxed">{state.translation}</p>
            </div>

            {state.suggestedWords.length > 0 && (
              <>
                <h2 className="eyebrow mt-8">
                  {t("transcript.vocabulary")}
                </h2>
                <div className="mt-4 flex flex-wrap gap-3">
                  {state.suggestedWords.map((word) => (
                    <VocabularyChip
                      key={word}
                      word={word}
                      isLoading={state.interrogatingWord === word}
                      onClick={() => interrogateWord(word)}
                    />
                  ))}
                </div>
              </>
            )}

            <GlassButton type="button" glow="solid" onClick={onSave} className="mt-8 h-12 w-full">
              <span className="flex items-center justify-center gap-2">
                <BookmarkAddIcon className="size-5" />
                <span className="text-label-large font-bold">{t("transcript.save")}</span>
              </span>
            </GlassButton>
          </aside>
        )}
      </div>

      <Snackbar message={snackbar} variant={snackbarVariant} onDismiss={() => setSnackbar(null)} />

      <WordDetailsSheet
        details={state.wordDetails}
        tappedWord={state.wordDetailsFor}
        onDismiss={dismissWordDetails}
        onSave={(details) => {
          dismissWordDetails();
          void saveWordDetails(details).then((saved) => {
            if (saved) showSnackbar(t("transcript.saved"));
          });
        }}
      />
    </div>
  );
}

/**
 * The keyboard route into the app, for browsers with no Web Speech API.
 *
 * Feeds the same handler an utterance does, so translation, grammar, word details
 * and saving all behave identically — the only thing missing is the microphone.
 */
type InputMode = "speak" | "type";

/**
 * Speak / Type toggle. Two buttons with aria-pressed rather than colour alone,
 * so a screen reader hears which mode is on.
 */
function InputModeSwitch({
  mode,
  onChange,
  disabled = false,
  compact = false,
  className = "",
  t,
}: {
  mode: InputMode;
  onChange: (mode: InputMode) => void;
  disabled?: boolean;
  compact?: boolean;
  className?: string;
  t: (key: TKey) => string;
}) {
  const options: { id: InputMode; label: TKey; icon: typeof MicIcon }[] = [
    { id: "speak", label: "transcript.modeSpeak", icon: MicIcon },
    { id: "type", label: "transcript.modeType", icon: EditIcon },
  ];
  return (
    <div
      role="group"
      aria-label={t("transcript.inputMode")}
      className={`flex items-center gap-1.5 rounded-xl bg-surface-container-high/60 p-1 border border-outline-variant/30 ${className}`}
    >
      {options.map(({ id, label, icon: Icon }) => (
        <button
          key={id}
          type="button"
          aria-pressed={mode === id}
          disabled={disabled}
          onClick={() => onChange(id)}
          className={`flex items-center gap-2 rounded-lg font-bold transition-all disabled:cursor-not-allowed disabled:opacity-50 ${
            compact ? "min-h-8 px-3 py-1 text-label-small" : "min-h-10 px-4 py-1.5 text-label-medium"
          } ${
            mode === id
              ? "bg-secondary-container text-on-secondary-container border border-outline-variant/50 shadow-sm"
              : "text-on-surface-variant hover:text-on-surface"
          }`}
        >
          <Icon className={compact ? "size-3.5" : "size-4"} />
          <span>{t(label)}</span>
        </button>
      ))}
    </div>
  );
}

function TypedInput({
  text,
  onChange,
  onSubmit,
  isBusy,
  inputRef,
  t,
}: {
  text: string;
  onChange: (text: string) => void;
  onSubmit: (text: string) => void;
  isBusy: boolean;
  inputRef?: (input: HTMLInputElement | null) => void;
  t: (key: TKey, params?: (string | number)[]) => string;
}) {
  const submit = () => {
    if (!text.trim() || isBusy) return;
    // The draft is cleared by the parent only after the analysis succeeds.
    onSubmit(text);
  };

  return (
    <form className="mt-4 w-full max-w-md" onSubmit={(event) => { event.preventDefault(); submit(); }}>
      <GlassTextField
        inputRef={inputRef}
        lang="de"
        autoComplete="off"
        value={text}
        onChange={(event) => onChange(event.target.value)}
        label={t("transcript.typeInstead")}
        placeholder={t("transcript.typePlaceholder")}
        disabled={isBusy}
      />
      <GlassButton
        type="submit"
        glow="solid"
        className="mt-3 h-12 w-full min-h-[48px]"
        disabled={isBusy || text.trim().length === 0}
      >
        {t("transcript.translateTyped")}
      </GlassButton>
    </form>
  );
}

/** The dialect names, keyed the way Settings keys them. */
const DIALECT_LABELS: Record<Dialect, TKey> = {
  "de-DE": "settings.dialectDe",
  "de-AT": "settings.dialectAt",
  "de-CH": "settings.dialectCh",
};

/**
 * Which German the recogniser is listening for, and a way to change it.
 *
 * A native select keeps the dialect accessible without changing the control's
 * layout when it receives keyboard focus.
 */
function DialectChip({
  selected,
  onSelect,
  t,
}: {
  selected: Dialect;
  onSelect: (dialect: Dialect) => void;
  t: (key: TKey, params?: (string | number)[]) => string;
}) {
  return (
    <div className="relative inline-flex max-w-full items-center">
      <select
        value={selected}
        onChange={(e) => onSelect(e.target.value as Dialect)}
        aria-label={t("settings.dialectHeader")}
        className="min-h-11 max-w-full cursor-pointer appearance-none rounded-xl border border-outline-variant/55 bg-surface-container-high py-1.5 pl-3 pr-9 text-label-medium text-on-surface focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-azure-glow"
      >
        {DIALECTS.map((dialect) => (
          <option key={dialect} value={dialect} className="bg-surface text-on-surface">
            {t(DIALECT_LABELS[dialect])}
          </option>
        ))}
      </select>
      <svg className="pointer-events-none absolute right-2.5 size-4 text-on-surface-variant" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
        <path d="M7 10l5 5 5-5z" />
      </svg>
    </div>
  );
}
