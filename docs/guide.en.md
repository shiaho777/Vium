# Using the Vium foundation build

[Back to the project](../README.en.md) · [简体中文](guide.md) · [Privacy policy](https://shiaho.sbs/en/vium/privacy/)

You can browse without an account. Open a new tab and enter a URL or search query in the address bar. Tap the numbered button on the toolbar to switch between open tabs. To open a link in a new tab, press and hold the link and choose that option in the menu.

## Recommendations and translation

- To **revisit a page**, turn on **Settings → Local recommendations**. New tabs suggest pages from your bookmarks and history on this device. You can hide individual suggestions. Recommendations are off by default.
- To **translate a page**, open the menu in a regular tab and select **Translate**. Vium tries the system translation service first. On Android 11 and later, you can also download ML Kit models for supported languages and translate offline.
- To **keep your profile local**, leave sync off. Searches, website visits and model downloads still connect to their respective services.

## Backups and sync

Open **Settings → Sync and backup**. Bookmarks and folders are selected by default. You can include browsing history separately. Archives exclude passwords, cookies, autofill data, open tabs and private sessions.

| Goal | Steps |
| --- | --- |
| Back up offline or switch phones | Choose **Back up to file** and set a password of at least eight characters. Transfer the file to the other device, choose **Restore from file**, enter the password and review the merge. |
| Keep a shared file up to date | Choose **Sync with an existing file** and select a writable Vium archive in the Android file picker. A merge updates the file, so keep a separate backup. |
| Sync through Google Drive | Choose **Sync with Google Drive**, grant access and review the changes. On the other device, select the same Google account and enter the same backup password. |

**Keep the password separate from your backup.** Vium cannot recover a lost password. Drive sync uses Google Play services, requests only `drive.appdata` and stores the encrypted archive in Vium’s private app data folder. It operates independently of Chrome Sync and requires no Vium server.

**Sync automatically** and **Sync deletions both ways** are off by default. Android schedules background work. Only previously synced items are eligible for deletion. If you rename the same bookmark differently on two devices, automatic sync pauses. Select the same sync target again, review the changes and approve the merge to keep both versions.

## Screenshots

| Local recommendations | Offline translation | Sync and backup |
| :---: | :---: | :---: |
| <img src="screenshots/local-recommendations.png" width="220" alt="A new tab suggesting bookmarks and recently visited pages from this device"> | <img src="screenshots/translation.png" width="220" alt="A French test page translated into Chinese offline, with one paragraph left in French"> | <img src="screenshots/sync-and-backup.png" width="220" alt="Settings for file backups, restore and optional Google Drive sync"> |

## Custom builds

Drive sync in a build you sign yourself requires an Android OAuth client registered for the application ID and signing certificate. End users do not need a Google Cloud project. See [publisher setup](../overlay/vium/DRIVE.md) (Chinese).
