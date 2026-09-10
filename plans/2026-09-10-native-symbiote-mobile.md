# Native Symbiote mobile app with Firebase notifications

The Android client becomes a Pi-chat-only companion for Mony. It uses the authenticated Pi bridge at `http://100.102.154.63:8096`, reconnects to persisted sessions, receives Firebase Cloud Messaging data notifications for pending Pi dialogs, and opens the relevant session when tapped. The Work/ADO interface and its port-8095 path are removed from the mobile app.

Firebase configuration is supplied as an untracked `app/google-services.json`; no server credential belongs in this repository. The server-side credential is SOPS-encrypted on Mony.
