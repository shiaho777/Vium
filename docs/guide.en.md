# Using the Vium foundation build

[Back to the project](../README.en.md) · [简体中文](guide.md) · [Privacy policy](https://shiaho.sbs/en/vium/privacy/)

You can browse without an account. Open a new tab and enter a URL or search query in the address bar. Tap the numbered button on the toolbar to switch between open tabs. To open a link in a new tab, press and hold the link and choose that option in the menu.

## One-handed browsing

On phones, the toolbar starts at the bottom. Chromium may temporarily move it to the top on a new tab, while editing an address or while finding text. Turn on **Settings → Classic layout** to restore the original toolbar. Turn it off to switch back. Each layout remembers its address bar position and keeps your open tabs.

1. Open an article from a search result and tap **Keep** halfway through. Vium keeps the article in a background tab and takes the original tab back one step. For an ordinary return, use the back arrow or Android’s back gesture.
2. Open another article. Swipe the address bar sideways or tap a tab group icon to compare pages. Tap **View** in the confirmation to jump straight to the tab you kept. Swipe up on the bottom address bar or tap the tab count to see all tabs.
3. When you return, Vium tries to restore the page and reading position. Content changes, redirects and WebView limitations can affect the result. Scrolling manually cancels any pending position adjustment.

**Keep** is available for fully loaded, eligible web pages reached from another web page with a known GET navigation. It stays hidden in private tabs, on sensitive pages and during some redirects. If Vium detects form edits or cannot capture the navigation history, it leaves the current page open. A kept tab may need a connection to load again.

## Put frequent actions within reach

- Open a new tab. Hold a **home page shortcut** and drag it onto another to move it. **Continue browsing** shows up to two recently used web pages in this window. Tap one to return to its tab.
- Tap **⋮** to open the bottom menu and drag actions into your preferred order. The first four actions that work on a new tab appear on the home page. For example, move **Settings** to the first position to put it first on the home page too. Page actions such as Find and Translate appear when available.
- To **pin an action to the toolbar**, drag it to the pin area in the menu. The same area appears when you hold a home page shortcut. Drop another action there to replace it, or tap the pinned name in the menu to remove it. The button hides when space is tight or the current page does not support the action. Hold the button to reopen the menu.
- In the **address bar**, type part of a title or address and tap a **Switch to tab** result to return to that page. Pressing Enter still searches or opens the address you typed. Private tabs and pages marked as sensitive are excluded from regular tab suggestions and **Continue browsing**.

Tap **Full menu** for all the original Chromium commands. **Classic layout** restores the original new tab page, address bar suggestions and menu. Your shortcut order and pinned action stay on this device and return when you switch back.

## One-handed gestures and link previews

In a regular tab, tap **⋮ → Gestures** to see your assignments. Hold **History** and drag it to **Swipe left**. Swiping left on the address bar now opens your history. To change it, drag **Downloads** onto the same spot. Tap an assigned action to restore the default.

| Gesture | Default action |
| --- | --- |
| Swipe left or right on the address bar | Switch to the adjacent tab |
| Swipe toward the screen center | Show all tabs. Swipe up from the bottom bar or down from the top bar |
| Hold **⋮** | Open the full Chromium menu |

Custom swipes take effect when you lift your finger. Slide back to where you started to cancel. If an action is unavailable on the current page, the gesture keeps its default behavior. Page scrolling and Android’s edge gestures stay unchanged.

Hold a link to see actions at the bottom of the screen. Drag them to rearrange them independently of your home page shortcuts. Tap **Full menu** for the other commands available for that link.

Choose **Preview page** to open the link. Tap the handle to expand or shrink the preview. Drag the handle down or tap Close to return to the article.

To keep reading or finish a form, tap **Open in new tab** at the top right of the preview. The same page moves into the tab without reloading. Your scroll position, unsent form entries, and back and forward history go with it. Closing the preview discards the session. Vium doesn’t save a separate copy of your draft.

Previews use your regular cookies and site settings, so sites may recognize your existing sign-in. Incognito tabs and Classic layout keep their original gestures and menus.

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
