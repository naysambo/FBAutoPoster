# FB Auto Poster (Android)

Queues posts and publishes them through the **Facebook app** by tapping its buttons for you
(Android Accessibility Service). Works on Android 7.0+.

## Get the APK (no computer needed)

1. Create a free account at github.com and make a **new repository** (e.g. `fb-auto-poster`).
2. Upload every file from this zip, keeping folders as they are (including `.github/workflows/build-apk.yml`).
   - On a phone it's easier to use the GitHub mobile site → "Add file" → "Upload files".
3. Open the **Actions** tab → "Build APK" → wait ~4 minutes for the green tick.
4. Open the finished run → **Artifacts** → download `FBAutoPoster-apk` → unzip → `FBAutoPoster.apk`.

Or with Android Studio: open the folder → Build → Build APK(s).

## Automatic tests (run on GitHub for every upload)

The **Actions** tab runs two kinds of tests:

1. **Unit tests**: post-time parsing, group links and earnings reading (`$0.39`, `US$1,234.56`,
   `1.234,56 €`, `25,000 ៛`), plus making sure a feed post that mentions "earnings" isn't counted.
2. **Emulator tests** on real Android **11 (API 30)** and **14 (API 34)** emulators. The real
   Facebook app can't run there, so a small **fake Facebook app** (`fakefb/`, test-only, never
   install it on your phone) copies Facebook's layout: "What's on your mind?", POST, group
   "Write something…", an "Uploading…" notification with a progress bar and Retry, and an
   earnings screen. The tests check:
   - Dashboard and Settings open without crashing
   - text post to the timeline
   - photo post: the photo reaches Facebook, the app waits for the upload notification
   - failed upload: the app presses Retry and the post succeeds
   - text post to a group
   - two posts in one run, in order
   - earnings are read ($12.34)
   - schedule time handling

Results: open the finished run → **Artifacts** → `emulator-test-report-api30` / `api34`
(HTML report, logcat and a screenshot of the last screen).

## Set up on the phone

1. Install the APK (allow "Install unknown apps" for your browser/file manager).
2. Open **FB Auto Poster** → "Open Accessibility settings" → turn on **FB Auto Poster**.
   - Android 13+: if the switch is greyed out, go to Settings → Apps → FB Auto Poster → ⋮ → **Allow restricted settings**.
3. Make sure the Facebook app is installed and logged in.

## Dashboard (opens first)

- **Current earnings** from your Facebook Professional dashboard, the change since the last
  reading, and a 30-day chart. Tap **Refresh earnings**, or just open your earnings in the
  Facebook app yourself and the amount is saved automatically. After scheduled posts it
  re-reads earnings at most every 6 hours. If your earnings are on another screen, copy that
  page's link in Facebook and paste it under **Earnings link**.
- **Today**: posted / failed / all-time counts.
- **Now**: what the app is doing and Facebook's live upload progress bar.
- **Schedule**: next post time and how many files are left.
- **Recent posts** with ✅/❌ and the reason.

## Upload tracking (Facebook's notification)

Turn on **notification access** for FB Auto Poster (Dashboard → Finish setup, or Settings → step 1).
The app then reads Facebook's "Uploading…" notification and:
- waits for each video to finish uploading before starting the next post;
- marks a post ✅ only when Facebook says the upload finished;
- presses Facebook's own **Retry** once if an upload fails, then marks it ❌ and puts the
  file back in the line for the next time slot;
- moves/deletes the file right after Facebook confirms (instead of waiting 15 minutes).

Without notification access everything still works the old way.

## Use

- Add one or more posts (text, plus an optional image).
- Tick **My timeline** and/or paste **group IDs/links** (one per line).
- Set min/max wait between posts and number of rounds → **Start**.
- Keep the screen on and unlocked. Return to the app and press **Stop** at any time.

## Daily auto-post from a folder

1. Put your videos/images in one folder on the phone, e.g. `Movies/FBPosts`.
2. For each one you can add a caption file with **the same name**:
   ```
   01_sunset.mp4   +  01_sunset.txt   → caption = text inside 01_sunset.txt
   02_promo.mp4    (no .txt)          → caption = "02_promo"
   ```
   Files are posted in name order, so number them `01_`, `02_`, `03_`…
3. In the app, step 5: **Choose folder**, enter the times (e.g. `08:00, 12:00, 19:30`),
   and the **number of contents to post at each time**, then tick **Schedule ON**.
4. The app remembers what was posted and continues with the next files each day.
   With "Start over" ticked it repeats from the first file when the folder is used up.
   **Restart list** starts again from the first file. **Post next now** tests it right away.
5. **After a file is posted**, choose one:
   - **Keep it in the folder** – nothing changes (the app just remembers it was posted).
   - **Move it to "Posted"** – the video/image and its `.txt` go into a `Posted` subfolder.
   - **Delete it permanently** – the video/image and its `.txt` are deleted from the phone.

   Moving/deleting happens 15 minutes after a successful post so Facebook can finish
   uploading. Failed posts are left alone. If you chose the folder in an older version,
   tap **Choose folder** again and pick the same folder so the app is allowed to change files.

For posts at the exact time:
- Keep the accessibility service on, the phone charged, and the Facebook app logged in.
- Tap "Let it run in the background (battery)" and allow it.
- Set **Screen lock to None or Swipe**. Android doesn't let any app unlock a PIN/pattern/fingerprint lock.
- Xiaomi/Oppo/Vivo/Realme: also turn on **Autostart** for FB Auto Poster in phone settings.

## How it works

| Target | What the app does |
|---|---|
| Timeline, text | Opens Facebook → taps "What's on your mind?" → types → taps Post |
| Timeline, image/video | Shares the file into Facebook's Feed composer → types caption → taps Post/Share |
| Group | Opens the group link in the app → taps "Write something…" → types → taps Post |

## Limits

- Videos/images are attached on timeline posts only; group posts get the caption text only.
- It finds buttons by their words. If your Facebook is in another language, edit
  "Button words" in the app (English and Khmer are filled in by default).
- Facebook changes its app often; if a step times out, check the log and adjust the words.
- Automated posting is against Facebook's terms. Many posts or many groups in a short
  time can get the account restricted — keep the waits long.
