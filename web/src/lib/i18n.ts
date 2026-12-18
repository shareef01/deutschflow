/**
 * i18n — the Android string resources (res/values + values-de) as a flat
 * dictionary. Every user-facing string in the app goes through t().
 *
 * The Android app is "du" throughout in German (a learning app — formal "Sie"
 * would sit oddly against flashcards and streaks); that tone is preserved here.
 */

export type Lang = "en" | "de";

export const STRINGS = {
  en: {
    // Navigation
    "nav.primary": "Primary navigation",
    "nav.transcript": "Transcript",
    "nav.history": "History",
    "nav.library": "Library",
    "nav.study": "Study",
    "nav.practice": "Practice",
    "nav.settings": "Settings",
    "nav.capture": "Capture",
    "nav.learn": "Learn",
    "nav.transcriptDescription": "Translate a sentence and explore its grammar.",
    "nav.historyDescription": "Find and revisit your past transcripts.",
    "nav.libraryDescription": "Organize the words you want to remember.",
    "nav.studyDescription": "Review flashcards and track your progress.",
    "nav.practiceDescription": "Work on pronunciation or try a German conversation.",
    "action.skipToContent": "Skip to content",
    "action.back": "Back",

    // Shared actions
    "action.speak": "Speak",
    "action.edit": "Edit",
    "action.delete": "Delete",
    "action.cancel": "Cancel",
    "action.save": "Save",
    "action.saving": "Saving…",
    "action.copy": "Copy",
    "action.close": "Close",
    "action.copied": "Copied to clipboard",
    "action.copyFailed": "Couldn't copy to clipboard",
    "action.retry": "Retry",
    "action.translate": "Translation",
    "action.ok": "OK",
    "action.search": "Search",

    // Transcript
    "speech.unavailableBody": "This browser can't recognise speech. Chrome, Edge and Safari can — or type a sentence below.",
    "transcript.translateTyped": "Translate",
    "transcript.typeInstead": "Type a German sentence",
    "transcript.inputMode": "Input mode",
    "transcript.modeSpeak": "Speak",
    "transcript.modeType": "Type",
    "transcript.typePlaceholder": "e.g. Wie geht es dir heute?",
    "transcript.listening": "Listening…",
    "transcript.hint": "Tap to start",
    "transcript.transcribing": "Transcribing…",
    "transcript.startRecording": "Start recording",
    "transcript.stopRecording": "Stop recording",
    "transcript.emptyTitle": "Turn everyday German into practice.",
    "transcript.emptyBody": "Speak or type a sentence to see its translation, explore the grammar, and save words you want to remember.",
    "transcript.useExample": "Use this example",
    "transcript.exampleTranslation": "I’d like a coffee.",
    "transcript.translation": "Translation",
    "transcript.vocabulary": "Vocabulary",
    "transcript.save": "Save to library",
    "transcript.saved": "Saved to your library.",
    "transcript.grammarSpotlight": "Grammar Spotlight",
    "transcript.placeholder": "Your transcript will appear here.",
    "wordSheet.article": "Article: {0}",
    "wordSheet.plural": "Plural: {0}",
    "wordSheet.verb": "Infinitive: {0}",
    "wordSheet.dictionaryForm": "Dictionary form of “{0}” — saved under this word.",
    "wordSheet.meaning": "Meaning",

    // History
    "history.searchHint": "Search transcript history…",
    "history.emptyTitle": "No transcripts found",
    "history.emptyBody": "Your transcript sessions will appear here.",
    "history.today": "Today",
    "history.yesterday": "Yesterday",
    "history.deleted": "Transcript deleted.",
    "history.words": "{0} words",
    "history.detailTitle": "Transcript",
    "history.noResults": "No matching transcripts",
    "history.noResultsBody": "Try a different search term or clear the filter.",
    "library.noResults": "No matching vocabulary",
    "library.noResultsBody": "Try a different search term or clear the filter.",
    "action.clearFilter": "Clear search",
    "history.emptyAction": "Start speaking",
    "action.undo": "Undo",

    // Library
    "library.deleteFailed": "Couldn't delete that word. Try again.",
    "library.saveFailed": "Couldn't save that word. Try again.",
    "library.wordDeleted": "Word deleted.",
    "library.searchHint": "Search words or translations…",
    "library.emptyTitle": "Your library is empty",
    "library.emptyBody": "Your vocabulary will appear here as you learn. Add a word, or save one from a transcript.",
    "library.addWord": "Add a word",
    "library.moreActions": "More actions",
    "library.statWords": "Words",
    "library.statPhrases": "Phrases",
    "library.statExamples": "With example",
    "library.sortBy": "Sort vocabulary by",
    "library.sortNewest": "Newest",
    "library.sortAlphabetical": "A–Z",
    "library.dialogAddTitle": "Add a word",
    "library.dialogAddConfirm": "Add to library",
    "library.dialogEditTitle": "Edit word",
    "library.dialogEditConfirm": "Save changes",
    "library.fieldGerman": "German",
    "library.fieldTranslation": "Translation",
    "library.fieldArticle": "Article",
    "library.noArticle": "No article",
    "library.addSenseHint": "Use the same German spelling to add another meaning. Its reviews stay separate.",
    "library.resultCount": "{0} of {1} words",

    // Word detail
    "detail.emptyTitle": "Select a word",
    "detail.emptyBody":
      "Choose an item from your library to view detailed information and examples.",
    "detail.context": "Context and usage",
    "detail.example": "Example sentence",
    "detail.back": "Back to library",
    "detail.linguisticConnections": "Linguistic Connections",
    "detail.synonyms": "Synonyms",
    "detail.antonyms": "Antonyms",
    "detail.noRelations": "No synonyms or antonyms saved for this word yet.",
    "detail.grammar": "Grammar",
    "detail.plural": "Plural",
    "detail.forms": "Forms",

    // Study
    "study.loadError": "Couldn't load study cards. Try again.",
    "study.extraPractice": "Nothing is due today — this is extra practice, so your schedule won't change.",
    "study.reviewNotSaved": "Couldn't save that review. Try answering the card again.",
    "study.sessionChanged": "This card changed elsewhere. Your study session has been refreshed.",
    "study.emptyTitle": "Ready to study?",
    "study.emptyBody": "Save some German phrases and we'll build your first study session.",
    "study.session": "Study session",
    "study.remaining": "{0} cards remaining",
    "study.again": "Again",
    "study.hard": "Hard",
    "study.good": "Good",
    "study.easy": "Easy",
    "srs.intervalSoon": "< 10m",
    "srs.intervalDays": "{0}d",
    "srs.intervalMonths": "{0}mo",
    "srs.intervalYears": "{0}y",
    "study.tapToFlip": "Tap to flip",
    "study.revealToGrade": "Show the answer to grade this card",
    "study.shortcutHint": "Space flips · 1–4 grades",
    "study.showGerman": "Show the German word",
    "study.showTranslation": "Show the translation",
    "study.skip": "Skip",
    "study.progressCounter": "Card {0} of {1}",
    "study.reviewedStat": "{0} cards reviewed",
    "study.shortcutsHint": "Shortcuts: Space flip • 1-4 rate • S skip",
    "study.completedTitle": "Session Complete! 🎉",
    "study.completedBody": "You've reviewed all cards due today. Keep the momentum going!",
    "study.completedAction": "Return to Dashboard",
    "study.completedRestart": "Drill Again",

    // Dashboard - the Study tab's first pane. The Android values live in
    // res/values/strings.xml under dashboard_*; keep the two in step.
    "dashboard.tab": "Dashboard",
    "dashboard.flashcardsTab": "Flashcards",
    "dashboard.startReview": "Start Daily Review",
    "dashboard.dueTodayBanner": "{0} cards due for review",
    "dashboard.dueTodayBannerOne": "{0} card due for review",
    "dashboard.dueTodayBody": "Strengthen your German memory retention with targeted review.",
    "dashboard.srsBadge": "Spaced repetition",
    "dashboard.allCaughtUp": "All caught up! No reviews due.",
    "dashboard.allCaughtUpBody": "Ready to practice speaking or explore your vocabulary.",
    "dashboard.today": "Today",
    "dashboard.practiceAnyway": "Practise anyway",
    "dashboard.noWords": "Start your library",
    "dashboard.noWordsBody": "Save words from a transcript or add them in the Library. They'll appear here when they're due.",
    "dashboard.goToTranscript": "Go to Transcript",
    "dashboard.openLibrary": "Open Library",
    "dashboard.progress": "Your progress",
    "dashboard.wordsTotal": "{0} words in your library",
    "dashboard.wordsTotalOne": "{0} word in your library",
    "dashboard.heatmapLess": "Less",
    "dashboard.heatmapMore": "More",
    "dashboard.dailyGoal": "Daily goal",
    "dashboard.goalAchieved": "Goal achieved!",
    "dashboard.xpRemaining": "{0} XP remaining",
    "dashboard.streak": "🔥 {0} day streak",
    "dashboard.streakOne": "🔥 {0} day streak",
    "dashboard.retention": "Vocabulary retention",
    "dashboard.mastered": "Mastered",
    "dashboard.learning": "Learning",
    "dashboard.new": "New",
    "dashboard.heatmap": "Activity heatmap",
    "dashboard.heatmapSub": "Past 12 weeks",
    "dashboard.heatmapSummary": "Active on {0} of the past {1} days",
    "dashboard.xp": "XP",


    // Practice
    "practice.tab": "Repetition",
    "practice.intro": "Listen to the German sentence, then tap Speak and say it back.",
    "practice.listenRepeat": "Listen and repeat",
    "practice.listen": "Listen",
    "practice.speak": "Speak",
    "practice.evaluate": "Evaluate",
    "practice.next": "Next",
    "practice.speechUnavailable": "Microphone practice is unavailable in this browser. You can still listen to the sentences.",
    // These say what was measured, not how well you speak. The screen used to
    // report "Perfect pronunciation" on a result it has no way to judge: it
    // compares the recogniser's transcript against the sentence, and the Web
    // Speech API exposes nothing per-phoneme. A count of the words it reported
    // back is the claim the data supports. The count governs no noun, so a
    // single-word target does not read as "1 words".
    "practice.feedbackPerfect": "All words heard, in order.",
    "practice.feedbackGood": "Words heard: {0} of {1}.",
    "practice.feedbackKeepGoing": "Words heard: {0} of {1}. Try the highlighted ones again.",
    "practice.feedbackCaption": "This checks what the speech recogniser heard, not your accent.",

    // Roleplay
    "roleplay.tab": "Roleplay",
    "roleplay.scenarioBerlinBakery": "Ordering at a Berlin Bakery",
    "roleplay.restart": "Restart conversation",
    "roleplay.thinking": "AI is thinking...",
    "roleplay.stopSend": "Stop & Send",
    "roleplay.speakReply": "Speak to Reply",
    "roleplay.typePlaceholder": "Type your message in German…",
    "roleplay.send": "Send",
    "roleplay.scenario": "Scenario",
    "roleplay.yourGoals": "Your goals",
    "roleplay.jumpToLatest": "Jump to latest",
    "roleplay.voiceUnavailable": "Voice input is unavailable in this browser. You can type your responses below.",

    // Settings
    "settings.backupHeader": "Backup",
    "settings.backupBody": "Your library lives only in this browser. Clearing site data, switching browser, or the browser reclaiming space will take it. Keep a copy.",
    "settings.backupDownload": "Download a copy",
    "settings.backupRestore": "Restore from a file",
    "settings.backupExportEncrypted": "Export encrypted backup",
    "settings.backupExportUnencrypted": "Export unencrypted backup",
    "settings.backupImport": "Import backup",
    "settings.backupPassword": "Password",
    "settings.backupConfirmPassword": "Confirm password",
    "settings.backupIncorrectPassword": "Incorrect password.",
    "settings.backupPasswordMismatch": "Passwords do not match.",
    "settings.backupPasswordRequired": "Password is required to decrypt this backup.",
    "settings.backupInvalidBackup": "Invalid backup file.",
    "settings.backupCreated": "Backup created.",
    "settings.backupCompleted": "Import completed.",
    "settings.backupCompletedRoleplaySkipped":
      "Import completed. Skipped roleplay messages ({0}) to keep your active conversation. To load the backup's conversation instead, export a backup first if you want to save your current chat, then restart Roleplay in Practice and re-import this file.",
    "settings.backupEncryptedWarning": "Unencrypted backups contain your vocabulary, transcripts, and AI conversation history in plaintext. Encrypted backups protect this data with a password.",
    "settings.backupDownloaded": "Backup downloaded.",
    "settings.backupRestored": "Library restored. Existing words were merged, not replaced.",
    "settings.backupFailed": "Couldn't build the backup. Try again.",
    "settings.backupCapacity": "Backups are limited to 50 MB. This backup was not created or imported; your library is unchanged.",
    "settings.backupInvalid": "That file isn't a DeutschFlow library export.",
    "settings.backupNewer": "That backup was made by a newer version of DeutschFlow. Update this app, then try again.",
    "settings.backupStorageFailed": "The file was fine, but the library couldn't be written. Nothing was imported \u2014 free up space and try again.",
    "settings.speechPrivacy": "Speech is recognised by your browser, which sends the audio to its vendor (Google in Chrome and Edge, Apple in Safari). The Android app recognises speech on the device instead.",
    "settings.ttsPrivacy": "Text-to-speech is provided by your browser/device speech engine and may use network-backed voices depending on your system.",
    "settings.cefrHeader": "Learner Level (CEFR)",
    "settings.cefrAuto": "Auto / Not set",
    "settings.storageStatusHeader": "Storage Durability",
    "settings.storageStatusPersisted": "Persistent (protected from eviction)",
    "settings.storageStatusBestEffort": "Best-effort (browser may evict under storage pressure)",
    "settings.storageRequestPersist": "Enable persistent storage",
    "settings.storagePersistSuccess": "Persistent storage granted.",
    "settings.storagePersistFailed": "Could not grant persistent storage.",
    "settings.aiHeader": "AI & Translation",
    "settings.apiKeyLabel": "Groq API key",
    "settings.apiKeyHint": "Paste your Groq key here",
    "settings.apiKeyReplace": "Enter a new key to replace the saved one",
    "settings.apiKeySavedState": "A key is saved on this device.",
    "settings.apiKeyNone": "No key saved — translation is unavailable.",
    "settings.showKey": "Show API key",
    "settings.hideKey": "Hide API key",
    "settings.apiKeyRemove": "Remove saved key",
    "settings.aiPrivacy": "When you translate, look up a word or practise a roleplay, the text you submit (including your transcript and earlier roleplay turns) is sent directly from this browser to Groq, using your key. Groq's own terms and privacy policy apply. Nothing is sent to Groq until you use one of these features.",
    "settings.progressHeader": "Learning progress",
    "settings.statVocabulary": "Vocabulary",
    "settings.statSessions": "Sessions",
    "settings.statXp": "XP points",
    "settings.statStreak": "Streak",
    "settings.audioHeader": "Audio",
    "settings.autoplay": "Auto-play German audio",
    "settings.dialectHeader": "Speech recognition",
    "settings.dataHeader": "Data",
    "settings.storageHeader": "Storage durability",
    "settings.storagePersisted": "Persistent storage is active",
    "settings.storageBestEffort": "Standard storage (may be cleared if device runs low on space)",
    "settings.storageRequest": "Request persistent storage",
    "settings.storageUnsupported": "Persistent storage is not supported in this browser",
    "settings.storageDescription": "Helps reduce the chance that the browser automatically clears your local data.",
    "settings.storageUsage": "Storage used: {0} MB",
    "settings.sessionHeader": "Session",
    "settings.sessionBody": "Sign out of this browser. Your library stays on this device, and anyone who logs in here with the site password will see it. On a shared device, log out and erase it instead.",
    "settings.eraseDevice": "Log out and erase this device",
    "settings.erasing": "Erasing…",
    "settings.eraseTitle": "Log out and erase this device?",
    "settings.eraseBody": "This logs you out and deletes everything DeutschFlow stores in this browser: your words, transcripts, study history, roleplay, settings and saved Groq key. Export a backup first if you want to keep them. This can't be undone.",
    "settings.eraseConfirm": "Log out and erase",
    "settings.eraseIncomplete": "You're logged out, but some data on this device couldn't be erased. Try again, or clear this site's data in your browser settings.",
    "settings.logout": "Log Out",
    "settings.loggingOut": "Logging out…",
    "settings.logoutFailedServer": "Logout failed. The server returned an error ({0}). Your session could not be terminated.",
    "settings.logoutFailedOffline": "Logout failed. You appear to be offline or the server is unreachable. A server connection is required to terminate your session.",
    "settings.backupLast": "Last backup: {0}",
    "settings.backupNever": "Never backed up",
    "settings.backupReminder": "You have {0} saved words without a recent backup. Download a copy to protect your data.",
    "settings.dialectDe": "Germany (de-DE)",
    "settings.dialectAt": "Austria (de-AT)",
    "settings.dialectCh": "Switzerland (de-CH)",
    "settings.clear": "Clear all progress",
    "settings.wipeTitle": "Wipe all progress?",
    "settings.wipeBody":
      "This will permanently delete your library, history, and earnings. This action is final.",
    "settings.wipeConfirm": "Delete everything",
    "settings.version": "DeutschFlow v{0}",
    "settings.privacyPolicy": "Privacy policy",

    // Settings outcomes
    "message.apiKeySaved": "API key saved.",
    "message.apiKeyNotSaved": "The key couldn't be stored. Try again, or restart the device.",
    "message.apiKeyRemoved": "API key removed. AI features stay off until you save a key again.",
    "message.apiKeyNotRemoved": "The key couldn't be removed. Try again.",
    "message.progressCleared": "Library, history and stats cleared.",
    "message.progressClearFailed": "Couldn't clear data. Try again.",

    // Speech recognition
    "speech.unavailable": "Speech recognition isn't available in this browser.",
    "speech.startFailed": "Couldn't start recording. Try again.",
    "speech.errorAudio": "Microphone unavailable. Close anything else using it and try again.",
    "speech.errorPermission":
      "Microphone access is off. Allow it for DeutschFlow in your browser's site settings.",
    "speech.errorNetwork": "No connection. Speech recognition needs network access.",
    "speech.errorNoMatch": "Didn't catch that. Try speaking again, a little slower.",
    "speech.errorTimeout": "No speech detected.",
    "speech.errorLanguageUnsupported":
      "This browser can't recognise this dialect. Try another one in Settings.",
    "speech.errorNotSupported": "This browser doesn't support the Web Speech API. Please use Chrome, Edge, or the Android app.",
    "speech.errorGeneric": "Speech recognition failed. Try again.",

    // Text to speech
    "tts.noGerman":
      "German speech isn't installed. Add a German voice under Text-to-speech output in your system's settings.",

    // AI translation
    "db.upgradeBlocked": "DeutschFlow is open in another tab on an older version. Close the other tabs and reload to finish updating.",
    "ai.noKey": "Add your Groq API key in Settings to get translations.",
    "ai.failed": "Translation failed: {0}",
    "ai.noResponse": "no response from Groq",
    "ai.unreadable": "Couldn't read the response. Try again.",
    "ai.cutOff": "The answer was cut off before it finished. Try a shorter sentence.",
    "ai.storageFailed": "Your data could not be saved or read. Free up space or try again.",
    "ai.keyRejected": "That API key was rejected. Check it in Settings.",
    "ai.rateLimited": "Too many requests for now. Try again in a minute.",
    "ai.rateLimitedSeconds": "Too many requests for now. Try again in {0}s.",
    "ai.status": "The service answered with {0}.",
    "ai.inputBlank": "Input cannot be blank",
    "ai.inputTooLong": "Input is too long (maximum {0} characters)",
    "ai.messageTooLong": "Message is too long (maximum {0} characters)",
    "ai.cancelled": "Request cancelled",
    "ai.timeout": "Groq didn't answer in time. Check your connection and try again.",

    // Streak plural
    "streak.days": "{0} days",
    "streak.day": "{0} day",

    // Language selector (web-only)
    "settings.languageHeader": "Language",
    "language.english": "English",
    "language.german": "Deutsch",

    // App error boundary (web-only)
    "error.title": "Something went wrong",
    "error.body": "This screen encountered an unexpected error. Your local library is safe.",
  },
  de: {
    // Navigation — "du" throughout, like the Android German resources.
    "nav.primary": "Hauptnavigation",
    "nav.transcript": "Transkript",
    "nav.history": "Verlauf",
    "nav.library": "Bibliothek",
    "nav.study": "Lernen",
    "nav.practice": "Üben",
    "nav.settings": "Einstellungen",
    "nav.capture": "Aufnehmen",
    "nav.learn": "Lernen und üben",
    "nav.transcriptDescription": "Übersetze einen Satz und entdecke seine Grammatik.",
    "nav.historyDescription": "Finde deine bisherigen Transkripte und lies sie nach.",
    "nav.libraryDescription": "Sammle die Wörter, die du dir merken möchtest.",
    "nav.studyDescription": "Wiederhole Karteikarten und verfolge deinen Fortschritt.",
    "nav.practiceDescription": "Übe die Aussprache oder führe ein Gespräch auf Deutsch.",
    "action.skipToContent": "Zum Inhalt springen",
    "action.back": "Zurück",

    "action.speak": "Vorlesen",
    "action.edit": "Bearbeiten",
    "action.delete": "Löschen",
    "action.cancel": "Abbrechen",
    "action.save": "Speichern",
    "action.saving": "Wird gespeichert…",
    "action.copy": "Kopieren",
    "action.close": "Schließen",
    "action.copied": "In die Zwischenablage kopiert",
    "action.copyFailed": "Kopieren fehlgeschlagen",
    "action.retry": "Wiederholen",
    "action.translate": "Übersetzung",
    "action.ok": "OK",
    "action.search": "Suchen",

    "speech.unavailableBody": "Dieser Browser kann keine Sprache erkennen. Chrome, Edge und Safari können es — oder tippe unten einen Satz.",
    "transcript.translateTyped": "Übersetzen",
    "transcript.typeInstead": "Deutschen Satz eingeben",
    "transcript.inputMode": "Eingabeart",
    "transcript.modeSpeak": "Sprechen",
    "transcript.modeType": "Tippen",
    "transcript.typePlaceholder": "z. B. Wie geht es dir heute?",
    "transcript.listening": "Hört zu…",
    "transcript.hint": "Zum Starten tippen",
    "transcript.transcribing": "Wird transkribiert…",
    "transcript.startRecording": "Aufnahme starten",
    "transcript.stopRecording": "Aufnahme beenden",
    "transcript.emptyTitle": "Übe Deutsch mit Sätzen aus dem Alltag.",
    "transcript.emptyBody": "Sprich oder tippe einen Satz, um die Übersetzung und Grammatik zu sehen und neue Wörter zu speichern.",
    "transcript.useExample": "Beispiel verwenden",
    "transcript.exampleTranslation": "Eine höfliche Bestellung im Café.",
    "transcript.translation": "Übersetzung",
    "transcript.vocabulary": "Wortschatz",
    "transcript.save": "In Bibliothek speichern",
    "transcript.saved": "In deiner Bibliothek gespeichert.",
    "transcript.grammarSpotlight": "Grammatik-Fokus",
    "transcript.placeholder": "Deine Mitschrift erscheint hier.",
    "wordSheet.article": "Artikel: {0}",
    "wordSheet.plural": "Plural: {0}",
    "wordSheet.verb": "Infinitiv: {0}",
    "wordSheet.dictionaryForm": "Grundform von „{0}“ – wird unter diesem Wort gespeichert.",
    "wordSheet.meaning": "Bedeutung",

    "history.searchHint": "Verlauf durchsuchen…",
    "history.emptyTitle": "Keine Transkripte gefunden",
    "history.emptyBody": "Deine Transkript-Sitzungen erscheinen hier.",
    "history.today": "Heute",
    "history.yesterday": "Gestern",
    "history.deleted": "Transkript gelöscht.",
    "history.words": "{0} Wörter",
    "history.detailTitle": "Mitschrift",
    "history.noResults": "Keine passenden Transkripte",
    "history.noResultsBody": "Versuche einen anderen Suchbegriff oder setze den Filter zurück.",
    "library.noResults": "Keine passenden Wörter",
    "library.noResultsBody": "Versuche einen anderen Suchbegriff oder setze den Filter zurück.",
    "action.clearFilter": "Suche löschen",
    "history.emptyAction": "Aufnahme starten",
    "action.undo": "Rückgängig",

    "library.deleteFailed": "Das Wort konnte nicht gelöscht werden. Versuche es erneut.",
    "library.saveFailed": "Das Wort konnte nicht gespeichert werden. Versuche es erneut.",
    "library.wordDeleted": "Wort gelöscht.",
    "library.searchHint": "Wörter oder Übersetzungen suchen…",
    "library.emptyTitle": "Deine Bibliothek ist leer",
    "library.emptyBody": "Dein Wortschatz erscheint hier, während du lernst. Füge ein Wort hinzu oder speichere eins aus einem Transkript.",
    "library.addWord": "Wort hinzufügen",
    "library.moreActions": "Weitere Aktionen",
    "library.statWords": "Wörter",
    "library.statPhrases": "Sätze",
    "library.statExamples": "Mit Beispielsatz",
    "library.sortBy": "Wortschatz sortieren nach",
    "library.sortNewest": "Neueste",
    "library.sortAlphabetical": "A–Z",
    "library.dialogAddTitle": "Wort hinzufügen",
    "library.dialogAddConfirm": "Zur Bibliothek hinzufügen",
    "library.dialogEditTitle": "Wort bearbeiten",
    "library.dialogEditConfirm": "Änderungen speichern",
    "library.fieldGerman": "Deutsch",
    "library.fieldTranslation": "Übersetzung",
    "library.fieldArticle": "Artikel",
    "library.noArticle": "Ohne Artikel",
    "library.addSenseHint": "Verwende dieselbe Schreibweise für eine weitere Bedeutung. Sie wird separat gelernt.",
    "library.resultCount": "{0} von {1} Wörtern",

    "detail.emptyTitle": "Wähle ein Wort",
    "detail.emptyBody":
      "Wähle einen Eintrag aus deiner Bibliothek, um Details und Beispiele zu sehen.",
    "detail.context": "Kontext und Verwendung",
    "detail.example": "Beispielsatz",
    "detail.back": "Zurück zur Bibliothek",
    "detail.linguisticConnections": "Sprachliche Verbindungen",
    "detail.synonyms": "Synonyme",
    "detail.antonyms": "Antonyme",
    "detail.noRelations": "Für dieses Wort sind noch keine Synonyme oder Antonyme gespeichert.",
    "detail.grammar": "Grammatik",
    "detail.plural": "Plural",
    "detail.forms": "Formen",

    "study.loadError": "Lernkarten konnten nicht geladen werden. Bitte erneut versuchen.",
    "study.extraPractice": "Heute ist nichts fällig — das ist zusätzliche Übung, dein Plan ändert sich dadurch nicht.",
    "study.reviewNotSaved": "Diese Bewertung konnte nicht gespeichert werden. Beantworte die Karte noch einmal.",
    "study.sessionChanged": "Diese Karte wurde an anderer Stelle geändert. Deine Lernsitzung wurde aktualisiert.",
    "study.emptyTitle": "Bereit zum Lernen?",
    "study.emptyBody": "Speichere ein paar deutsche Sätze und wir bauen deine erste Lernsitzung.",
    "study.session": "Lernsitzung",
    "study.remaining": "{0} Karten übrig",
    "study.again": "Nochmal",
    "study.hard": "Schwer",
    "study.good": "Gut",
    "study.easy": "Leicht",
    "srs.intervalSoon": "< 10 Min.",
    "srs.intervalDays": "{0} T.",
    "srs.intervalMonths": "{0} Mon.",
    "srs.intervalYears": "{0} J.",
    "study.tapToFlip": "Zum Umdrehen tippen",
    "study.revealToGrade": "Zeige die Antwort, um diese Karte zu bewerten",
    "study.shortcutHint": "Leertaste dreht um · 1–4 bewertet",
    "study.showGerman": "Das deutsche Wort zeigen",
    "study.showTranslation": "Die Übersetzung zeigen",
    "study.skip": "Überspringen",
    "study.progressCounter": "Karte {0} von {1}",
    "study.reviewedStat": "{0} Karten wiederholt",
    "study.shortcutsHint": "Tastatur: Leertaste Umdrehen • 1-4 Bewerten • S Überspringen",
    "study.completedTitle": "Sitzung geschafft! 🎉",
    "study.completedBody": "Alle fälligen Karten sind erledigt. Weiter so — dein Deutsch bleibt fit!",
    "study.completedAction": "Zur Übersicht",
    "study.completedRestart": "Nochmal üben",

    "dashboard.tab": "Übersicht",
    "dashboard.flashcardsTab": "Karteikarten",
    "dashboard.startReview": "Tägliche Wiederholung starten",
    "dashboard.dueTodayBanner": "{0} Karten heute fällig",
    "dashboard.dueTodayBannerOne": "{0} Karte heute fällig",
    "dashboard.dueTodayBody": "Festige deine Wörter mit gezielter Wiederholung.",
    "dashboard.srsBadge": "Verteilte Wiederholung",
    "dashboard.allCaughtUp": "Alles erledigt! Keine Wiederholungen fällig.",
    "dashboard.allCaughtUpBody": "Zeit zum Sprechen üben oder um deinen Wortschatz zu entdecken.",
    "dashboard.today": "Heute",
    "dashboard.practiceAnyway": "Trotzdem üben",
    "dashboard.noWords": "Leg deine Bibliothek an",
    "dashboard.noWordsBody": "Speichere Wörter aus einem Transkript oder füge sie in der Bibliothek hinzu. Sie erscheinen hier, sobald sie fällig sind.",
    "dashboard.goToTranscript": "Zum Transkript",
    "dashboard.openLibrary": "Bibliothek öffnen",
    "dashboard.progress": "Dein Fortschritt",
    "dashboard.wordsTotal": "{0} Wörter in deiner Bibliothek",
    "dashboard.wordsTotalOne": "{0} Wort in deiner Bibliothek",
    "dashboard.heatmapLess": "Weniger",
    "dashboard.heatmapMore": "Mehr",
    "dashboard.dailyGoal": "Tagesziel",
    "dashboard.goalAchieved": "Ziel erreicht!",
    "dashboard.xpRemaining": "{0} XP verbleibend",
    "dashboard.streak": "🔥 {0} Tage Serie",
    "dashboard.streakOne": "🔥 {0} Tag in Folge",
    "dashboard.retention": "Wortschatz-Gedächtnis",
    "dashboard.mastered": "Meisterhaft",
    "dashboard.learning": "Lernend",
    "dashboard.new": "Neu",
    "dashboard.heatmap": "Aktivitäts-Heatmap",
    "dashboard.heatmapSub": "Letzte 12 Wochen",
    "dashboard.heatmapSummary": "Aktiv an {0} der letzten {1} Tage",
    "dashboard.xp": "XP",


    // Practice
    "practice.tab": "Wiederholung",
    "practice.intro":
      "Höre den deutschen Satz an, tippe dann auf Sprechen und sage ihn nach.",
    "practice.listenRepeat": "Hören und nachsprechen",
    "practice.listen": "Anhören",
    "practice.speak": "Sprechen",
    "practice.evaluate": "Auswerten",
    "practice.next": "Weiter",
    "practice.speechUnavailable": "Mikrofon-Übungen sind in diesem Browser nicht verfügbar. Du kannst dir die Sätze weiterhin anhören.",
    "practice.feedbackPerfect": "Alle Wörter erkannt, in der richtigen Reihenfolge.",
    "practice.feedbackGood": "Erkannte Wörter: {0} von {1}.",
    "practice.feedbackKeepGoing":
      "Erkannte Wörter: {0} von {1}. Versuche die markierten noch einmal.",
    "practice.feedbackCaption":
      "Geprüft wird, was die Spracherkennung verstanden hat, nicht deine Aussprache.",

    // Roleplay
    "roleplay.tab": "Rollenspiel",
    "roleplay.scenarioBerlinBakery": "Bestellen in einer Berliner Bäckerei",
    "roleplay.restart": "Gespräch neu starten",
    "roleplay.thinking": "Denkt nach...",
    "roleplay.stopSend": "Stopp & senden",
    "roleplay.speakReply": "Tippen, um zu antworten",
    "roleplay.typePlaceholder": "Schreibe deine Nachricht auf Deutsch…",
    "roleplay.send": "Senden",
    "roleplay.scenario": "Szenario",
    "roleplay.yourGoals": "Deine Ziele",
    "roleplay.jumpToLatest": "Zu den neuesten",
    "roleplay.voiceUnavailable": "Spracheingabe ist in diesem Browser nicht verfügbar. Du kannst deine Antworten unten eintippen.",

    "settings.backupHeader": "Sicherung",
    "settings.backupBody": "Deine Bibliothek liegt nur in diesem Browser. Wenn du die Websitedaten löschst, den Browser wechselst oder der Browser Speicher freigibt, ist sie weg. Bewahre eine Kopie auf.",
    "settings.backupDownload": "Kopie herunterladen",
    "settings.backupRestore": "Aus Datei wiederherstellen",
    "settings.backupExportEncrypted": "Verschlüsseltes Backup exportieren",
    "settings.backupExportUnencrypted": "Unverschlüsseltes Backup exportieren",
    "settings.backupImport": "Backup importieren",
    "settings.backupPassword": "Passwort",
    "settings.backupConfirmPassword": "Passwort bestätigen",
    "settings.backupIncorrectPassword": "Falsches Passwort.",
    "settings.backupPasswordMismatch": "Passwörter stimmen nicht überein.",
    "settings.backupPasswordRequired": "Passwort zum Entschlüsseln erforderlich.",
    "settings.backupInvalidBackup": "Ungültige Backup-Datei.",
    "settings.backupCreated": "Backup erstellt.",
    "settings.backupCompleted": "Import abgeschlossen.",
    "settings.backupCompletedRoleplaySkipped":
      "Import abgeschlossen. Übersprungene Rollenspiel-Nachrichten ({0}), um dein aktives Gespräch zu behalten. Um stattdessen das Gespräch aus dem Backup zu laden, exportiere zuerst ein Backup, falls du deinen aktuellen Chat sichern möchtest, starte dann das Rollenspiel unter „Üben“ neu und importiere diese Datei erneut.",
    "settings.backupEncryptedWarning": "Unverschlüsselte Backups enthalten deinen Wortschatz, Transkripte und Konversationen im Klartext. Verschlüsselte Backups schützen diese Daten mit einem Passwort.",
    "settings.backupDownloaded": "Sicherung heruntergeladen.",
    "settings.backupRestored": "Bibliothek wiederhergestellt. Vorhandene Wörter wurden zusammengeführt, nicht ersetzt.",
    "settings.backupFailed": "Die Sicherung konnte nicht erstellt werden. Versuche es erneut.",
    "settings.backupCapacity": "Sicherungen sind auf 50 MB begrenzt. Diese Sicherung wurde weder erstellt noch importiert; deine Bibliothek bleibt unverändert.",
    "settings.backupInvalid": "Diese Datei ist kein DeutschFlow-Bibliotheksexport.",
    "settings.backupNewer": "Diese Sicherung stammt aus einer neueren Version von DeutschFlow. Aktualisiere die App und versuche es erneut.",
    "settings.backupStorageFailed": "Die Datei war in Ordnung, aber die Bibliothek konnte nicht geschrieben werden. Es wurde nichts importiert \u2014 schaffe Speicherplatz und versuche es erneut.",
    "settings.speechPrivacy": "Die Spracherkennung übernimmt dein Browser und sendet die Aufnahme an dessen Anbieter (Google in Chrome und Edge, Apple in Safari). Die Android-App erkennt Sprache stattdessen auf dem Gerät.",
    "settings.ttsPrivacy": "Sprachausgabe nutzt die Sprach-Engine deines Browsers/Geräts und kann je nach System netzwerkgestützte Stimmen verwenden.",
    "settings.cefrHeader": "Lernniveau (GER)",
    "settings.cefrAuto": "Automatisch / Nicht festgelegt",
    "settings.storageStatusHeader": "Speicherbeständigkeit",
    "settings.storageStatusPersisted": "Beständig (vor Bereinigung geschützt)",
    "settings.storageStatusBestEffort": "Standard (Browser kann Speicher bei Platzmangel bereinigen)",
    "settings.storageRequestPersist": "Beständigen Speicher aktivieren",
    "settings.storagePersistSuccess": "Beständiger Speicher gewährt.",
    "settings.storagePersistFailed": "Beständiger Speicher konnte nicht aktiviert werden.",
    "settings.aiHeader": "KI & Übersetzung",
    "settings.apiKeyLabel": "Groq-API-Schlüssel",
    "settings.apiKeyHint": "Füge hier deinen Groq-Schlüssel ein",
    "settings.apiKeyReplace": "Neuen Schlüssel eingeben, um den gespeicherten zu ersetzen",
    "settings.apiKeySavedState": "Ein Schlüssel ist auf diesem Gerät gespeichert.",
    "settings.apiKeyNone": "Kein Schlüssel gespeichert — Übersetzung nicht verfügbar.",
    "settings.showKey": "API-Schlüssel anzeigen",
    "settings.hideKey": "API-Schlüssel verbergen",
    "settings.apiKeyRemove": "Gespeicherten Schlüssel entfernen",
    "settings.aiPrivacy": "Wenn du übersetzt, ein Wort nachschlägst oder ein Rollenspiel übst, wird der eingegebene Text (auch dein Transkript und frühere Rollenspiel-Beiträge) direkt von diesem Browser mit deinem Schlüssel an Groq gesendet. Es gelten die Bedingungen und die Datenschutzerklärung von Groq. Ohne diese Funktionen wird nichts an Groq gesendet.",
    "settings.progressHeader": "Lernfortschritt",
    "settings.statVocabulary": "Wörter",
    "settings.statSessions": "Sitzungen",
    "settings.statXp": "XP-Punkte",
    "settings.statStreak": "Serie",
    "settings.audioHeader": "Audio",
    "settings.autoplay": "Deutsche Aussprache automatisch abspielen",
    "settings.dialectHeader": "Spracherkennung",
    "settings.dataHeader": "Daten",
    "settings.storageHeader": "Speicherdauerhaftigkeit",
    "settings.storagePersisted": "Dauerhafter Speicher ist aktiv",
    "settings.storageBestEffort": "Standard-Speicher (kann bei Platzmangel gelöscht werden)",
    "settings.storageRequest": "Dauerhaften Speicher anfordern",
    "settings.storageUnsupported": "Dauerhafter Speicher wird in diesem Browser nicht unterstützt",
    "settings.storageDescription": "Hilft zu verhindern, dass der Browser deine lokalen Daten automatisch löscht.",
    "settings.storageUsage": "Belegter Speicher: {0} MB",
    "settings.sessionHeader": "Sitzung",
    "settings.sessionBody": "Melde dich von diesem Browser ab. Deine Bibliothek bleibt auf diesem Gerät, und jeder, der sich hier mit dem Website-Passwort anmeldet, sieht sie. Auf einem geteilten Gerät melde dich stattdessen ab und lösche sie.",
    "settings.eraseDevice": "Abmelden und Gerät löschen",
    "settings.erasing": "Wird gelöscht…",
    "settings.eraseTitle": "Abmelden und dieses Gerät löschen?",
    "settings.eraseBody": "Du wirst abgemeldet, und alles, was DeutschFlow in diesem Browser speichert, wird gelöscht: deine Wörter, Transkripte, Lernverlauf, Rollenspiele, Einstellungen und dein gespeicherter Groq-Schlüssel. Exportiere vorher ein Backup, wenn du sie behalten möchtest. Das kann nicht rückgängig gemacht werden.",
    "settings.eraseConfirm": "Abmelden und löschen",
    "settings.eraseIncomplete": "Du bist abgemeldet, aber einige Daten auf diesem Gerät konnten nicht gelöscht werden. Versuche es erneut oder lösche die Website-Daten in deinen Browser-Einstellungen.",
    "settings.logout": "Abmelden",
    "settings.loggingOut": "Abmelden…",
    "settings.logoutFailedServer": "Abmeldung fehlgeschlagen. Der Server meldete einen Fehler ({0}). Deine Sitzung konnte nicht beendet werden.",
    "settings.logoutFailedOffline": "Abmeldung fehlgeschlagen. Du bist offline oder der Server ist nicht erreichbar. Eine Internetverbindung ist erforderlich, um deine Sitzung zu beenden.",
    "settings.backupLast": "Letzte Sicherung: {0}",
    "settings.backupNever": "Noch nie gesichert",
    "settings.backupReminder": "Du hast {0} Wörter ohne aktuelle Sicherung. Lade eine Kopie herunter, um Datenverlust zu vermeiden.",
    "settings.dialectDe": "Deutschland (de-DE)",
    "settings.dialectAt": "Österreich (de-AT)",
    "settings.dialectCh": "Schweiz (de-CH)",
    "settings.clear": "Fortschritt löschen",
    "settings.wipeTitle": "Gesamten Fortschritt löschen?",
    "settings.wipeBody":
      "Damit werden Bibliothek, Verlauf und Punkte endgültig gelöscht. Das lässt sich nicht rückgängig machen.",
    "settings.wipeConfirm": "Alles löschen",
    "settings.version": "DeutschFlow v{0}",
    "settings.privacyPolicy": "Datenschutzerklärung",

    "message.apiKeySaved": "API-Schlüssel gespeichert.",
    "message.apiKeyNotSaved":
      "Der Schlüssel konnte nicht gespeichert werden. Versuche es erneut oder starte das Gerät neu.",
    "message.apiKeyRemoved":
      "API-Schlüssel entfernt. KI-Funktionen bleiben aus, bis du wieder einen Schlüssel speicherst.",
    "message.apiKeyNotRemoved": "Der Schlüssel konnte nicht entfernt werden. Versuche es erneut.",
    "message.progressCleared": "Bibliothek, Verlauf und Statistiken gelöscht.",
    "message.progressClearFailed": "Daten konnten nicht gelöscht werden. Versuche es erneut.",

    "speech.unavailable": "Spracherkennung ist in diesem Browser nicht verfügbar.",
    "speech.startFailed": "Aufnahme konnte nicht gestartet werden. Versuche es erneut.",
    "speech.errorAudio":
      "Mikrofon nicht verfügbar. Schließe andere Programme, die es benutzen, und versuche es erneut.",
    "speech.errorPermission":
      "Der Mikrofonzugriff ist aus. Erlaube ihn für DeutschFlow in den Einstellungen deines Browsers.",
    "speech.errorNetwork": "Keine Verbindung. Die Spracherkennung braucht Netzzugang.",
    "speech.errorNoMatch": "Das habe ich nicht verstanden. Sprich noch einmal, etwas langsamer.",
    "speech.errorTimeout": "Keine Sprache erkannt.",
    "speech.errorLanguageUnsupported":
      "Dieser Browser erkennt diesen Dialekt nicht. Wähle in den Einstellungen einen anderen.",
    "speech.errorNotSupported": "Dieser Browser unterstützt die Web Speech API nicht. Bitte Chrome, Edge oder die Android-App verwenden.",
    "speech.errorGeneric": "Spracherkennung fehlgeschlagen. Versuche es erneut.",

    // Text to speech (in German section)
    "tts.noGerman":
      "Deutsche Sprachausgabe ist nicht installiert. Füge eine deutsche Stimme unter „Text-in-Sprache-Ausgabe“ in den Systemeinstellungen hinzu.",

    "db.upgradeBlocked": "DeutschFlow ist in einem anderen Tab in einer älteren Version geöffnet. Schließe die anderen Tabs und lade neu, um das Update abzuschließen.",
    "ai.noKey": "Trage deinen Groq-API-Schlüssel in den Einstellungen ein, um Übersetzungen zu erhalten.",
    "ai.failed": "Übersetzung fehlgeschlagen: {0}",
    "ai.noResponse": "keine Antwort von Groq",
    "ai.unreadable": "Die Antwort war nicht lesbar. Versuche es erneut.",
    "ai.cutOff": "Die Antwort wurde abgeschnitten, bevor sie fertig war. Versuche einen kürzeren Satz.",
    "ai.storageFailed": "Deine Daten konnten nicht gespeichert oder gelesen werden. Gib Speicherplatz frei oder versuche es erneut.",
    "ai.keyRejected": "Dieser API-Schlüssel wurde abgelehnt. Prüfe ihn in den Einstellungen.",
    "ai.rateLimited": "Zu viele Anfragen im Moment. Versuche es in einer Minute erneut.",
    "ai.rateLimitedSeconds": "Zu viele Anfragen im Moment. Versuche es in {0} s erneut.",
    "ai.status": "Der Dienst antwortete mit {0}.",
    "ai.inputBlank": "Eingabe darf nicht leer sein",
    "ai.inputTooLong": "Eingabe ist zu lang (maximal {0} Zeichen)",
    "ai.messageTooLong": "Nachricht ist zu lang (maximal {0} Zeichen)",
    "ai.cancelled": "Anfrage abgebrochen",
    "ai.timeout": "Groq hat nicht rechtzeitig geantwortet. Prüfe deine Verbindung und versuche es erneut.",

    "streak.days": "{0} Tage",
    "streak.day": "{0} Tag",

    "settings.languageHeader": "Sprache",
    "language.english": "English",
    "language.german": "Deutsch",

    "error.title": "Etwas ist schiefgelaufen",
    "error.body": "Auf diesem Bildschirm ist ein unerwarteter Fehler aufgetreten. Deine lokale Bibliothek ist sicher.",
  },
} as const;

export type TKey = keyof (typeof STRINGS)["en"];

/** The shape of the reactive t from useI18n, for threading into components. */
export type TFunction = (key: TKey, params?: (string | number)[]) => string;

/** The language the app's non-React modules read at message-generation time. */
let currentLang: Lang = "en";
const langListeners = new Set<() => void>();

export function getCurrentLang(): Lang {
  return currentLang;
}

export function setCurrentLang(lang: Lang): void {
  if (currentLang === lang) return;
  currentLang = lang;
  for (const listener of langListeners) listener();
}

/** useSyncExternalStore surface — every useI18n instance sees the same value. */
export function subscribeLang(listener: () => void): () => void {
  langListeners.add(listener);
  return () => langListeners.delete(listener);
}

export function getLangSnapshot(): Lang {
  return currentLang;
}

/** Resolve the browser's preferred language: German UI when the browser is German. */
export function detectBrowserLang(): Lang {
  if (typeof window !== "undefined") {
    try {
      const saved = localStorage.getItem("deutschflow_lang");
      if (saved === "de" || saved === "en") return saved;
    } catch {
      // localStorage may be unavailable or blocked in private browsing
    }
  }
  if (typeof navigator === "undefined") return "en";
  const preferred = navigator.language?.toLowerCase() ?? "";
  return preferred.startsWith("de") ? "de" : "en";
}

/**
 * Translate a key with {0}/{1} positional params, mirroring %1$s in the
 * Android resources. Pure — takes the language explicitly, so it is testable
 * and usable from React without reading the module's current-language state.
 */
export function translate(lang: Lang, key: TKey, params?: (string | number)[]): string {
  const template = STRINGS[lang][key] ?? STRINGS.en[key] ?? key;
  return template.replace(/\{(\d)\}/g, (_, index: string) => {
    const value = params?.[Number(index)];
    return value !== undefined ? String(value) : "";
  });
}

/**
 * Translate using the module's current language — for non-React modules
 * (recognizer, tts, groq) that generate messages at call time.
 */
export function t(key: TKey, params?: (string | number)[]): string {
  return translate(getCurrentLang(), key, params);
}
