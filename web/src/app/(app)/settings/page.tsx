"use client";

import { useRef, useState } from "react";
import { useSettings } from "@/hooks/useSettings";
import { useI18n } from "@/hooks/useI18n";
import { GlassTextField } from "@/components/ui/GlassTextField";
import { GlassButton } from "@/components/ui/GlassButton";
import { GlassSwitch } from "@/components/ui/GlassSwitch";
import { ModalDialog } from "@/components/ui/ModalDialog";
import {
  CheckIcon,
  DeleteForeverIcon,
  VisibilityIcon,
  VisibilityOffIcon,
  WarningIcon
} from "@/components/icons";
import type { Lang } from "@/lib/i18n";
import { performLogout } from "@/lib/auth/logout";
import { db } from "@/lib/db";
import { eraseDeviceData } from "@/lib/db/erase";

export default function SettingsPage() {
  const {
    totalVocabulary,
    totalTranscripts,
    xp,
    streak,
    hasApiKey,
    selectedDialect,
    isAutoPlayEnabled,
    cefrLevel,
    saveCefrLevel,
    saveApiKey,
    removeApiKey,
    saveDialect,
    setAutoPlayEnabled,
    clearAllProgress,
    downloadBackup,
    restoreBackup,
    checkIfEncrypted,
    isPersisted,
    isPersistenceSupported,
    requestPersistence,
    storageUsage,
    lastBackupTime,
  } = useSettings();

  const { t, lang, changeLang } = useI18n();

  const [isLoggingOut, setIsLoggingOut] = useState(false);
  const [isErasing, setIsErasing] = useState(false);
  const [showEraseConfirm, setShowEraseConfirm] = useState(false);
  const [typedKey, setTypedKey] = useState("");
  const [isKeyVisible, setIsKeyVisible] = useState(false);
  const [showDeleteConfirm, setShowDeleteConfirm] = useState(false);
  const [message, setMessage] = useState<string | null>(null);

  const [showExportModal, setShowExportModal] = useState(false);
  const [exportPass, setExportPass] = useState("");
  const [exportPassConfirm, setExportPassConfirm] = useState("");
  const [exportError, setExportError] = useState<string | null>(null);

  const [pendingRestoreFile, setPendingRestoreFile] = useState<File | null>(null);
  const [importPass, setImportPass] = useState("");
  const [importError, setImportError] = useState<string | null>(null);

  const restoreInput = useRef<HTMLInputElement>(null);

  const onLogout = async (erase = false) => {
    setShowEraseConfirm(false);
    setIsLoggingOut(true);
    setIsErasing(erase);
    setMessage(null);

    const result = await performLogout(
      erase ? { eraseLocalData: async () => (await eraseDeviceData(db)).complete } : {}
    );
    if (result.localDataErased === false) {
      // Logged out, but the tab stayed so this can be said. The button stays
      // usable for a retry.
      setIsLoggingOut(false);
      setIsErasing(false);
      setMessage(t("settings.eraseIncomplete"));
    } else if (!result.success) {
      setIsLoggingOut(false);
      setIsErasing(false);
      if (result.errorType === "server") {
        setMessage(t("settings.logoutFailedServer", [String(result.statusCode ?? "error")]));
      } else {
        setMessage(t("settings.logoutFailedOffline"));
      }
    } else if (!result.privacyCleanupComplete) {
      console.warn("Logout completed on server, but local cache purge was incomplete:", result.cleanupWarning);
    }
  };

  const onRestore = async (event: React.ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = "";
    if (!file) return;

    const isEncrypted = await checkIfEncrypted(file);
    if (isEncrypted) {
      setPendingRestoreFile(file);
      setImportPass("");
      setImportError(null);
    } else {
      const result = await restoreBackup(file);
      setMessage(t(result.key, result.params));
    }
  };

  const onConfirmExport = async () => {
    if (!exportPass) {
      setExportError(t("settings.backupPasswordRequired"));
      return;
    }
    if (exportPass !== exportPassConfirm) {
      setExportError(t("settings.backupPasswordMismatch"));
      return;
    }
    setShowExportModal(false);
    const result = await downloadBackup(exportPass);
    setMessage(t(result));
    setExportPass("");
    setExportPassConfirm("");
    setExportError(null);
  };

  const onConfirmImport = async () => {
    if (!pendingRestoreFile) return;
    if (!importPass) {
      setImportError(t("settings.backupPasswordRequired"));
      return;
    }
    const result = await restoreBackup(pendingRestoreFile, importPass);
    if (result.key === "settings.backupIncorrectPassword") {
      setImportError(t("settings.backupIncorrectPassword"));
    } else {
      setPendingRestoreFile(null);
      setMessage(t(result.key, result.params));
    }
  };

  const onSaveKey = () => {
    void saveApiKey(typedKey).then((result) => {
      setMessage(t(result));
      setTypedKey("");
      setIsKeyVisible(false);
    });
  };

  const onRemoveKey = () => {
    void removeApiKey().then((result) => {
      setMessage(t(result));
      setTypedKey("");
      setIsKeyVisible(false);
    });
  };

  const onClearAll = () => {
    void clearAllProgress().then((result) => {
      setShowDeleteConfirm(false);
      setMessage(t(result));
    });
  };

  const dialects: { label: string; code: "de-DE" | "de-AT" | "de-CH" }[] = [
    { label: t("settings.dialectDe"), code: "de-DE" },
    { label: t("settings.dialectAt"), code: "de-AT" },
    { label: t("settings.dialectCh"), code: "de-CH" },
  ];

  const languages: { label: string; code: Lang }[] = [
    { label: t("language.english"), code: "en" },
    { label: t("language.german"), code: "de" },
  ];

  const cefrLevels: { label: string; code: string }[] = [
    { label: t("settings.cefrAuto"), code: "" },
    { label: "A1 (Beginner)", code: "A1" },
    { label: "A2 (Elementary)", code: "A2" },
    { label: "B1 (Intermediate)", code: "B1" },
    { label: "B2 (Upper Intermediate)", code: "B2" },
    { label: "C1+ (Advanced)", code: "C1+" },
  ];

  const streakLabel = streak === 1 ? t("streak.day", [streak]) : t("streak.days", [streak]);

  // Remind user to back up if they have 5+ vocabulary items and no backup in the last 7 days
  const needsBackupReminder =
    totalVocabulary >= 5 &&
    (!lastBackupTime || Date.now() - lastBackupTime > 7 * 86_400_000);

  return (
    <div className="mx-auto flex h-full min-h-0 w-full max-w-[var(--container-reading)] flex-col overflow-y-auto px-[var(--gutter)] pb-12">

      {/* Backup Freshness Reminder Banner */}
      {needsBackupReminder && (
        <div role="status" className="mt-6 flex items-start gap-3 rounded-[var(--radius-md)] bg-warning-container p-4">
          <WarningIcon className="mt-0.5 size-5 shrink-0 text-on-warning-container" />
          <div className="flex-1">
            <p className="text-body-medium text-on-warning-container">
              {t("settings.backupReminder", [totalVocabulary])}
            </p>
          </div>
        </div>
      )}

      {/* ---- Backup --------------------------------------------------------- */}
      <SectionHeader title={t("settings.backupHeader")} />

      <div className="glass-surface border border-on-surface/5 p-6">
        <p className="text-body-medium text-on-surface-variant">{t("settings.backupBody")}</p>
        <div className="mt-4 flex flex-col gap-2.5">
          <div className="flex flex-col gap-2 sm:flex-row">
            <GlassButton
              className="h-12 flex-1"
              glow="azure"
              onClick={() => {
                setExportPass("");
                setExportPassConfirm("");
                setExportError(null);
                setShowExportModal(true);
              }}
            >
              <span className="font-bold">{t("settings.backupExportEncrypted")}</span>
            </GlassButton>
            <GlassButton
              className="h-12 flex-1"
              onClick={() => restoreInput.current?.click()}
            >
              <span className="font-bold">{t("settings.backupImport")}</span>
            </GlassButton>
          </div>
          <GlassButton
            className="h-10 w-full"
            onClick={() => void downloadBackup().then((result) => setMessage(t(result)))}
          >
            <span className="text-label-medium text-on-surface-variant hover:text-on-surface">
              {t("settings.backupExportUnencrypted")}
            </span>
          </GlassButton>
        </div>
        <p className="mt-3 text-label-small text-on-surface-variant">
          {t("settings.backupEncryptedWarning")}
        </p>
        <p className="mt-2 text-label-small text-on-surface-variant">
          {lastBackupTime
            ? t("settings.backupLast", [new Date(lastBackupTime).toLocaleDateString()])
            : t("settings.backupNever")}
        </p>
        <input
          ref={restoreInput}
          type="file"
          accept="application/json,.json"
          aria-label={t("settings.backupImport")}
          className="hidden"
          onChange={onRestore}
        />
      </div>

      {/* ---- AI translation ------------------------------------------------- */}
      <SectionHeader title={t("settings.aiHeader")} />

      <div className="relative">
        <GlassTextField
          value={typedKey}
          onChange={(event) => setTypedKey(event.target.value)}
          label={t("settings.apiKeyLabel")}
          placeholder={
            hasApiKey ? t("settings.apiKeyReplace") : t("settings.apiKeyHint")
          }
          type={isKeyVisible ? "text" : "password"}
          autoComplete="off"
          autoCorrect="off"
          spellCheck={false}
          trailingIcon={
            <span className="flex shrink-0 items-center">
              <button
                type="button"
                onClick={() => setIsKeyVisible((visible) => !visible)}
                aria-label={isKeyVisible ? t("settings.hideKey") : t("settings.showKey")}
                className="press-scale rounded-full p-3 text-on-surface-variant"
              >
                {isKeyVisible ? <VisibilityOffIcon className="size-5" /> : <VisibilityIcon className="size-5" />}
              </button>
              <button
                type="button"
                onClick={onSaveKey}
                disabled={typedKey.trim().length === 0}
                aria-label={t("action.save")}
                className={`press-scale rounded-full p-3 ${
                  typedKey.trim().length > 0 ? "text-primary" : "text-on-surface-variant/40"
                }`}
              >
                <CheckIcon className="size-5" />
              </button>
            </span>
          }
        />
      </div>

      <p className="mt-2 px-1 text-label-medium text-on-surface-variant">{t("settings.aiPrivacy")}</p>

      <div className="mt-2 flex items-center justify-between gap-2 pl-1">
        <p className={`text-label-medium ${hasApiKey ? "text-on-surface-variant" : "text-error"}`}>
          {hasApiKey ? t("settings.apiKeySavedState") : t("settings.apiKeyNone")}
        </p>
        {hasApiKey && (
          <button
            type="button"
            onClick={onRemoveKey}
            className="press-scale rounded-[var(--radius-sm)] px-2 py-1 text-label-medium font-semibold text-error hover:bg-error/10"
          >
            {t("settings.apiKeyRemove")}
          </button>
        )}
      </div>

      {/* ---- Learning progress (2x2 Grid) ----------------------------------- */}
      <SectionHeader title={t("settings.progressHeader")} />

      <div className="glass-surface p-6 border border-on-surface/5">
        <div className="grid grid-cols-2 gap-6">
          <StatGridItem label={t("settings.statVocabulary")} value={String(totalVocabulary)} />
          <StatGridItem label={t("settings.statSessions")} value={String(totalTranscripts)} />
          <StatGridItem label={t("settings.statXp")} value={String(xp)} />
          <StatGridItem label={t("settings.statStreak")} value={streakLabel} />
        </div>
      </div>

      {/* ---- Audio preferences ---------------------------------------------- */}
      <SectionHeader title={t("settings.audioHeader")} />
      <div className="glass-surface">
        <div className="flex items-center justify-between p-4">
          <span className="text-body-large font-medium">{t("settings.autoplay")}</span>
          <GlassSwitch
            checked={isAutoPlayEnabled ?? true}
            disabled={isAutoPlayEnabled === undefined}
            onChange={setAutoPlayEnabled}
            label={t("settings.autoplay")}
          />
        </div>
      </div>
      <p className="mt-2 px-1 text-label-medium text-on-surface-variant">
        {t("settings.ttsPrivacy")}
      </p>

      {/* ---- Recognition dialect --------------------------------------------- */}
      <SectionHeader title={t("settings.dialectHeader")} />
      <RadioGroup name={t("settings.dialectHeader")} options={dialects} selected={selectedDialect} onSelect={saveDialect} />
      <p className="mt-3 px-1 text-label-medium text-on-surface-variant">
        {t("settings.speechPrivacy")}
      </p>

      {/* ---- Learner Level (CEFR) -------------------------------------------- */}
      <SectionHeader title={t("settings.cefrHeader")} />
      <RadioGroup name={t("settings.cefrHeader")} options={cefrLevels} selected={cefrLevel} onSelect={saveCefrLevel} />

      {/* ---- Language (web parity for Android 13+ per-app language) ---------- */}
      <SectionHeader title={t("settings.languageHeader")} />
      <RadioGroup name={t("settings.languageHeader")} options={languages} selected={lang} onSelect={changeLang} />

      {/* ---- Storage Durability ----------------------------------------------- */}
      <SectionHeader title={t("settings.storageHeader")} />
      <div className="glass-surface border border-on-surface/5 p-6">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <p className={`text-body-medium font-semibold ${isPersisted ? "text-tertiary" : "text-on-surface"}`}>
              {isPersisted ? t("settings.storagePersisted") : t("settings.storageBestEffort")}
            </p>
            <p className="mt-1 text-label-small text-on-surface-variant">
              {t("settings.storageDescription")}
            </p>
            {storageUsage && (
              <p className="mt-1 text-label-small text-on-surface-variant">
                {t("settings.storageUsage", [(storageUsage.usage / (1024 * 1024)).toFixed(1)])}
              </p>
            )}
            {!isPersistenceSupported && (
              <p className="mt-1 text-label-small text-on-surface-variant">
                {t("settings.storageUnsupported")}
              </p>
            )}
          </div>
          {isPersistenceSupported && !isPersisted && (
            <GlassButton
              type="button"
              onClick={() => void requestPersistence()}
              className="shrink-0"
            >
              <span className="text-label-medium font-bold">{t("settings.storageRequest")}</span>
            </GlassButton>
          )}
        </div>
      </div>

      {/* ---- Session ---------------------------------------------------------- */}
      <SectionHeader title={t("settings.sessionHeader")} />
      <div className="glass-surface border border-on-surface/5 p-6">
        <p className="text-body-medium text-on-surface-variant">
          {t("settings.sessionBody")}
        </p>
        <div className="mt-4">
          <GlassButton
            type="button"
            onClick={() => void onLogout()}
            disabled={isLoggingOut}
            className="w-full sm:w-auto"
          >
            <span className="font-bold text-on-surface">
              {isLoggingOut && !isErasing ? t("settings.loggingOut") : t("settings.logout")}
            </span>
          </GlassButton>
        </div>
        <div className="mt-3">
          <GlassButton
            type="button"
            glow="error"
            onClick={() => setShowEraseConfirm(true)}
            disabled={isLoggingOut}
            className="w-full sm:w-auto"
          >
            <span className="font-bold text-error">
              {isErasing ? t("settings.erasing") : t("settings.eraseDevice")}
            </span>
          </GlassButton>
        </div>
      </div>

      {/* ---- Data ------------------------------------------------------------- */}
      <SectionHeader title={t("settings.dataHeader")} />
      <button
        type="button"
        onClick={() => setShowDeleteConfirm(true)}
        className="flex min-h-14 w-full items-center gap-3 rounded-[var(--radius-md)] border border-error/50 px-5 py-3 text-left transition-colors hover:bg-error-container/40"
      >
        <DeleteForeverIcon className="size-5 shrink-0 text-error" />
        <span className="text-body-large font-bold text-error">{t("settings.clear")}</span>
      </button>

      <div className="mt-12 text-center">
        <p className="text-label-small text-on-surface-variant">
          {t("settings.version", ["1.3.0 Obsidian"])}
        </p>
        <a
          href="/privacy"
          target="_blank"
          rel="noopener"
          className="mt-3 inline-block text-label-large text-primary underline underline-offset-4"
        >
          {t("settings.privacyPolicy")}
        </a>
      </div>

      {/* ---- Modals ----------------------------------------------------------- */}
      {showDeleteConfirm && (
        <ModalDialog
          title={t("settings.wipeTitle")}
          onDismiss={() => setShowDeleteConfirm(false)}
          actions={
            <>
              <GlassButton onClick={() => setShowDeleteConfirm(false)}>{t("action.cancel")}</GlassButton>
              <GlassButton type="button" glow="error" onClick={onClearAll}>{t("settings.wipeConfirm")}</GlassButton>
            </>
          }
        >
          <p className="text-body-medium text-on-surface-variant pt-2">{t("settings.wipeBody")}</p>
        </ModalDialog>
      )}

      {showEraseConfirm && (
        <ModalDialog
          title={t("settings.eraseTitle")}
          onDismiss={() => setShowEraseConfirm(false)}
          actions={
            <>
              <GlassButton onClick={() => setShowEraseConfirm(false)}>{t("action.cancel")}</GlassButton>
              <GlassButton type="button" glow="error" onClick={() => void onLogout(true)}>
                {t("settings.eraseConfirm")}
              </GlassButton>
            </>
          }
        >
          <p className="text-body-medium text-on-surface-variant pt-2">{t("settings.eraseBody")}</p>
        </ModalDialog>
      )}

      {showExportModal && (
        <ModalDialog
          title={t("settings.backupExportEncrypted")}
          onDismiss={() => {
            setShowExportModal(false);
            setExportError(null);
          }}
          actions={
            <>
              <GlassButton onClick={() => setShowExportModal(false)}>
                {t("action.cancel")}
              </GlassButton>
              <GlassButton glow="deep" onClick={onConfirmExport}>
                {t("action.save")}
              </GlassButton>
            </>
          }
        >
          <div className="flex flex-col gap-4 pt-2">
            <GlassTextField
              label={t("settings.backupPassword")}
              type="password"
              value={exportPass}
              onChange={(e) => setExportPass(e.target.value)}
              autoComplete="new-password"
            />
            <GlassTextField
              label={t("settings.backupConfirmPassword")}
              type="password"
              value={exportPassConfirm}
              onChange={(e) => setExportPassConfirm(e.target.value)}
              autoComplete="new-password"
            />
            {exportError && (
              <p className="text-body-medium text-error">{exportError}</p>
            )}
          </div>
        </ModalDialog>
      )}

      {pendingRestoreFile != null && (
        <ModalDialog
          title={t("settings.backupImport")}
          onDismiss={() => {
            setPendingRestoreFile(null);
            setImportError(null);
          }}
          actions={
            <>
              <GlassButton onClick={() => setPendingRestoreFile(null)}>
                {t("action.cancel")}
              </GlassButton>
              <GlassButton glow="deep" onClick={onConfirmImport}>
                {t("action.ok")}
              </GlassButton>
            </>
          }
        >
          <div className="flex flex-col gap-4 pt-2">
            <p className="text-body-medium text-on-surface-variant">
              {t("settings.backupPasswordRequired")}
            </p>
            <GlassTextField
              label={t("settings.backupPassword")}
              type="password"
              value={importPass}
              onChange={(e) => setImportPass(e.target.value)}
              autoComplete="current-password"
            />
            {importError && (
              <p className="text-body-medium text-error">{importError}</p>
            )}
          </div>
        </ModalDialog>
      )}

      {message != null && (
        <ModalDialog onDismiss={() => setMessage(null)} actions={<GlassButton onClick={() => setMessage(null)}>{t("action.ok")}</GlassButton>}>
          <p className="text-body-medium text-on-surface pt-2">{message}</p>
        </ModalDialog>
      )}
    </div>
  );
}

function SectionHeader({ title }: { title: string }) {
  return (
    <h2 className="eyebrow mb-3 mt-10 w-full pl-1">{title}</h2>
  );
}

function RadioGroup<T extends string>({
  options,
  selected,
  onSelect,
  name,
}: {
  options: { label: string; code: T }[];
  selected: T;
  onSelect: (code: T) => void;
  name?: string;
}) {
  const groupName = name ? name.toLowerCase().replace(/[^a-z0-9]/g, "-") : "radio-group";

  return (
    <fieldset className="glass-surface border-none p-2 m-0">
      {name && <legend className="sr-only">{name}</legend>}
      <div className="flex flex-col gap-1">
        {options.map((option) => {
          const isSelected = selected === option.code;
          return (
            <label
              key={option.code}
              className="flex w-full cursor-pointer items-center gap-4 rounded-xl px-4 py-4 text-left transition-colors hover:bg-on-surface/5 focus-within:outline-2 focus-within:outline-azure-glow"
            >
              <input
                type="radio"
                name={groupName}
                value={option.code}
                checked={isSelected}
                onChange={() => onSelect(option.code)}
                className="size-5 shrink-0 cursor-pointer accent-[var(--color-primary)]"
              />
              <span
                className={`text-body-large font-bold ${
                  isSelected ? "text-on-surface" : "text-on-surface-variant"
                }`}
              >
                {option.label}
              </span>
            </label>
          );
        })}
      </div>
    </fieldset>
  );
}

function StatGridItem({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex flex-col gap-1">
      <p className="text-headline-small text-on-surface">{value}</p>
      <p className="text-label-medium text-on-surface-variant">{label}</p>
    </div>
  );
}
