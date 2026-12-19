# CompactCast privacy policy

*CompactCast, a podcast player for the Mudita Kompakt, by Slow Pixels (David Altizer). Effective November 30, 2026.*

## The short version

- CompactCast has no accounts, ads, analytics or tracking. There's no CompactCast server, so nobody at Slow Pixels sees
  what you follow or listen to.
- Your library, downloads, listening place, transcripts, edits, snips and keys stay on your phone.
- As it comes, CompactCast only talks to Apple's podcast directory (when you search) and to each show's own servers (for
  its feed and episodes), like any podcast player.
- AI editing is optional and off until you set it up. Nothing goes to Groq, OpenAI or Google until you add your own
  key or sign in there yourself, and then only what the table below lists.
- A problem report goes out only when you tap Send, and the screen shows everything in it first.

## What stays on your phone

- The shows you follow, your episodes and downloads, where you are in each one, and your settings.
- Transcripts, chapters and cuts, your instructions, and the corrections CompactCast learns from.
- Your snips.
- Your Groq and Gemini keys and your ChatGPT sign-in, sealed with Android's keystore in the app's private storage.

CompactCast turns off Android's cloud backup, so none of this is copied to a backup service. Uninstalling CompactCast
deletes all of it.

## What leaves your phone, and where it goes

| What | Where it goes | When |
|---|---|---|
| The words you search for and your country (two letters, from your SIM or your phone's region, so shows from where you live come first), and requests for the artwork of shows you open from the results | Apple's podcast directory | When you search in Add a podcast and open a result |
| Requests for feeds, episode audio, chapters and published transcripts | Each show's own servers. Like any podcast app, they see your internet address, and your download counts for the show. | When you follow a show, check for new episodes, play or download |
| Episode audio, in pieces | Groq, to turn speech into text | Only after you add your own Groq key and choose Groq for transcription (Settings › AI editing or Clean listening), and only for episodes that need a transcript: shows set to AI edits or Transcript only, or with Clean listening on. With "On this phone", audio never leaves. |
| The transcript, the show's and episode's titles, show notes and chapters, your instructions and your recent corrections for that show | ChatGPT (OpenAI, through your ChatGPT sign-in) or Gemini (Google, through your key) | Only after you sign in to ChatGPT or add a Gemini key in Settings › AI editing, and only for shows set to use it. The same service is asked who's speaking, and, on Christian shows, which scripture is read. |
| The words of a snip, and its show's and episode's titles | The same ChatGPT or Gemini | When you snip, only if one is set up, to write the snip's title and one-line summary. Without one, the title is the snip's first words. |
| Your Groq, Gemini or Readwise key, or your ChatGPT sign-in | The service it's for | When you add it, to check that it works (and, for ChatGPT and Gemini, which models you can use) |
| Snips you send | Notion or Readwise | Only if you connect them. Obsidian saves to a folder on your phone. |
| A problem report | A Google Form run by Slow Pixels. Reports are kept in a Google Sheet. | Only when you tap Send |

Groq, OpenAI and Google handle what you send under their own terms and privacy policies, on your own account, and may
process it in the United States. CompactCast works with Groq's and Google's free plans; its ChatGPT option needs a paid
ChatGPT plan (Go, Plus or Pro), and you'd pay any of them only if you chose a paid plan yourself. Google says its free Gemini tier may use what you send to improve its products; adding
billing to your Google account turns that off.

If you use slowpixels.com/setup to make a setup code, your keys stay in that page: it draws the code in your browser,
sends nothing anywhere and doesn't save them. CompactCast reads the code with the camera (Settings › AI editing › Scan
setup QR). The camera is used only on that screen, and nothing it sees is saved or sent.

With a USB cable and the Mac app Slow Pixels, your own Mac can read your library and play your downloads. Only the cable
connection can do that; no other app on the phone can.

## Problem reports

Settings › About › Report a problem sends:

- your note, if you write one;
- your CompactCast, MuditaOS and Android versions, and your phone model;
- which AI services are set up and which of their models CompactCast uses, and how many shows you follow;
- the most recent errors CompactCast has noted.

Before an error is saved, CompactCast removes keys, sign-in tokens, email addresses and web addresses, apart from which
AI service failed. So a report doesn't carry your keys or the names of the shows you listen to. Your note goes exactly as
you typed it.

Reports have no name or account attached. If you'd like a reply, put your email in the note. Reports are kept for up to
two years, then deleted. Once a report is sent, the errors in it are cleared from your phone.

## Your rights

Slow Pixels holds no data about you except problem reports you choose to send. You can ask for a report to be shown to
you or deleted by emailing david@slowpixels.com with roughly when you sent it. This applies wherever you live, including under the EU
General Data Protection Regulation and California's privacy laws. Reports are kept because you asked for help
(legitimate interest in fixing the app). Nothing is sold or shared for advertising.

CompactCast isn't directed at children and collects nothing that identifies anyone.

## What CompactCast doesn't do

- No ads, analytics or tracking, and nothing is sold or shared.
- No access to your location, contacts or microphone. The camera only on Scan setup QR, and only if you allow it.
- It asks Android for internet access, notifications (for playback controls), Bluetooth (for the Headphones setting),
  permission to keep playing and downloading in the background, and the camera when you open Scan setup QR.

## Changes and contact

If this changes, the new version will be posted here with a new date, and the app's changelog will say so.

Questions: Slow Pixels, David Altizer, david@slowpixels.com
