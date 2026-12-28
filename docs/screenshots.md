# Screenshots

[← Back to README](../README.md)

Captured from the debug build on a Pixel 10 Pro emulator (Android 17, 1280×2856, dark theme) using live API data. The video feed uses public sample clips. Two buttons float at the bottom right of every screen: the chat-rooms button, and the assistant's below it. Screenshots taken before the chat feature existed don't show the chat-rooms button. To refresh them, see [screenshots/README.md](screenshots/README.md).

- [With and without the server](#with-and-without-the-server)
- [Server question and sign in](#server-question-and-sign-in)
- [Settings](#settings)
- [Countries](#countries) · [Business](#business-yelp-pizza--beer) · [DoorDash](#doordash) · [Videos](#videos-tiktok-style-feed)
- [Chat](#chat) · [Assistant](#assistant)

## With and without the server

On first launch the app asks whether the local relay server (`server/chat-relay`) is running. Both clips start from a fresh install.

| Without the server | With the server |
| :---: | :---: |
| <img src="clips/no-server-mode.gif" width="300" alt="Clip: answer No to the server question, the Countries tab opens, the chat asks for a name, the chats list shows offline, the person menu has only Edit your name, and Settings shows the server switch off"> | <img src="clips/server-mode.gif" width="300" alt="Clip: answer Yes, create an account, enable fingerprint sign-in and touch the sensor, the tabs open, the gear opens Settings with the server on, fingerprint sign-in on, the signed-in email, Change password and Delete account, and Change password opens with both fields filled, then Cancel"> |
| **No, continue without** → the tabs, with no sign in. Chat asks for a name once and stays on the device (offline here, since no server runs). Settings shows **Use the local server** off | **Yes, use the server** → **Create account** → **Enable fingerprint sign-in?** → the tabs. The gear opens Settings: the account, fingerprint sign-in, sign out, **Change password** and **Delete account** |

The system fingerprint prompt is a secure window, so Android records it as black. That's the dark frame in the server clip.

## Server question and sign in

See [Auth](features/auth.md).

| Server question | Server not running | Sign in | Create account |
| :---: | :---: | :---: | :---: |
| <img src="screenshots/server-mode-dialog.png" width="200" alt="Dialog: Have you started the local server? with Yes, use the server and No, continue without"> | <img src="screenshots/server-unreachable.png" width="200" alt="Dialog: Can't reach the server, nothing answers at http://10.0.2.2:8080/, with Continue without and Retry"> | <img src="screenshots/auth-login.png" width="200" alt="Sign in screen with email and password fields, a disabled Sign in button and a link to create an account"> | <img src="screenshots/auth-register.png" width="200" alt="Create account form filled with display name Sam Lee, an email and a hidden password"> |
| Asked once on first launch; the answer is remembered | **Yes** checks `GET /healthz` first. If nothing answers: **Retry** or **Continue without** | Email and password; **Sign in** turns on once both are filled | The display name becomes the chat name everywhere |

| Enable fingerprint? | Sign in with fingerprint |
| :---: | :---: |
| <img src="screenshots/auth-biometric-offer.png" width="200" alt="Dialog: Enable fingerprint sign-in? explaining the password is encrypted on the device and unlocks only with the fingerprint, with Not now and Enable"> | <img src="screenshots/auth-login-fingerprint.png" width="200" alt="Sign in screen with a Sign in with fingerprint button and the note Signs in as sam@example.test"> |
| Offered once after a password sign in or registration. **Enable** opens the system fingerprint prompt | After the session ends (here: signed out), the sign-in screen offers fingerprint sign-in for the saved account and opens the prompt by itself once |

| Can't connect (staging) |
| :---: |
| <img src="screenshots/auth-connection-banner.png" width="200" alt="Sign in screen with a red banner at the top: Can't connect. Check your internet connection. Retry, with Retry as a link"> |
| Staging and release don't ask the server question. When the server can't be reached, **Sign in** and **Create account** show this banner; **Retry** checks again, and it goes by itself when the network is back |

## Settings

Opened from the gear in every top bar. See [Settings](features/settings.md).

| Without the server | Signed in | Turning the server off |
| :---: | :---: | :---: |
| <img src="screenshots/settings-local.png" width="200" alt="Settings: Server and account section with Use the local server off, then Video settings with autoplay and the playback engine"> | <img src="screenshots/settings-server.png" width="200" alt="Settings: Use the local server on, Fingerprint sign-in on, Signed in as alex@example.test with Sign out, Sign out of all devices, Change password and Delete account, then Video settings"> | <img src="screenshots/settings-confirm-local.png" width="200" alt="Dialog over Settings: Stop using the server? This signs you out on this device and clears chat here, with Cancel and Continue"> |
| **Server & account** has only the switch; **Video settings** follow | The account, fingerprint sign-in, both sign-out options, **Change password** and **Delete account** | Asks first, because it signs out on this device and clears chat |

| Change password | Delete account |
| :---: | :---: |
| <img src="screenshots/settings-change-password.png" width="200" alt="Dialog over Settings: Change password, saying every other device signed in to this account is signed out, with Current password and New password (at least 8 characters) filled, Cancel and Change"> | <img src="screenshots/settings-delete-account.png" width="200" alt="Dialog over Settings: Delete your account? This can't be undone, every device is signed out, the email can be used again, and sent messages stay marked Deleted user; Current password filled, Cancel and Delete"> |
| Needs the current password. Every other device is signed out; this one stays signed in | Needs the current password. Signs out everywhere and goes back to Sign in |

## Countries

| Country list | Search | Country detail |
| :---: | :---: | :---: |
| <img src="screenshots/countries.png" width="240" alt="Alphabetical list of countries with letter headers"> | <img src="screenshots/countries-search.png" width="240" alt="Searching countries for 'can'"> | <img src="screenshots/country-detail.png" width="240" alt="Canada detail with flag, capital, language and currency"> |
| A–Z sections; tap the search icon to filter | Matches name, code or capital (debounced) | Flag emoji, code, capital, region, language, currency |

## Business (Yelp "Pizza & Beer")

| Pizza & beer list | Beer filter | Change location | Business detail |
| :---: | :---: | :---: | :---: |
| <img src="screenshots/business.png" width="200" alt="Nearby pizza places with photos, ratings, price, distance and a heart button; three places are liked"> | <img src="screenshots/business-filter-beer.png" width="200" alt="List filtered to beer places with one liked"> | <img src="screenshots/business-address-dialog.png" width="200" alt="Dialog to enter an address or use the current location"> | <img src="screenshots/business-detail.png" width="200" alt="Business detail with a filled heart in the top bar, photo, rating, categories and weekly hours"> |
| Sections by category, search by name, All/Pizza/Beer chips, heart to like | Category filter; likes are kept across filters | Type an address or use device location | Like from the top bar; the list shows the same status when you go back |

## DoorDash

| Restaurant list |
| :---: |
| <img src="screenshots/doordash.png" width="240" alt="DoorDash tab showing the error view with a Try Again button"> |
| The configured `DOORDASH_SERVER_ENDPOINT` currently returns **HTTP 404**, so this shows the shared error view with **Try Again**. The list and detail screens render once the endpoint responds. |

## Videos (TikTok-style feed)

| Feed | Settings | End of the feed |
| :---: | :---: | :---: |
| <img src="screenshots/videos.png" width="240" alt="A portrait clip playing full screen with the engine chip, autoplay toggle and settings button on top and the title at the bottom"> | <img src="screenshots/videos-settings.png" width="240" alt="Video settings bottom sheet with an autoplay switch and a choice between the Media3 PreloadManager and the player pool"> | <img src="screenshots/videos-end.png" width="240" alt="The page after the last video saying you are all caught up"> |
| Swipe up and down; the next videos are already buffered. Tap to pause. The chip shows the active engine | Autoplay (also on the toolbar chip) and the playback engine, both saved. The same controls are in [Settings](#settings) | A page after the last loaded video shows *Loading more videos…*, *Retry*, or the end of the feed |

| Rotate to fullscreen |
| :---: |
| <img src="screenshots/videos-fullscreen.png" width="600" alt="Landscape: the current video fills the screen with the system bars, bottom tabs and chat button hidden"> |
| Landscape plays the current video fullscreen: system bars, bottom tabs, the chat button and the overlays are hidden, and swiping is off. Playback continues without rebuffering |

## Chat

Captured against the local relay server (`server/chat-relay`), with the other people played by scripted users. See [Testing locally with the relay server](features/chat.md#testing-locally-with-the-relay-server).

| Unread badge | Rooms | Room | Search |
| :---: | :---: | :---: | :---: |
| <img src="screenshots/chat-fab.png" width="200" alt="Countries tab with the chat button above the assistant's showing a badge of 6 unread messages"> | <img src="screenshots/chat-rooms.png" width="200" alt="Chats list: Weekend Football, Android Devs and Book Club with unread badges 3, 2 and 1, then Hiking Club, and a New room button"> | <img src="screenshots/chat-room.png" width="200" alt="Hiking Club conversation: Alex's and Priya's messages on the left with their names, the user's own on the right"> | <img src="screenshots/chat-search.png" width="200" alt="Searching rooms for 'club': Hiking Club marked Open and Book Club marked Join"> |
| The chat button counts unread messages across all rooms; the badge goes once everything is read | Most recent activity first, with the last message and an unread count per room | Your messages on the right, others' on the left with the sender's name | Searches room names on the server as you type; joined rooms say **Open** |

| Name already taken | Not sent → resend | Delete a room |
| :---: | :---: | :---: |
| <img src="screenshots/chat-room-exists.png" width="200" alt="Dialog: A room named Photo Walks already exists. Do you want to join it?"> | <img src="screenshots/chat-resend.png" width="200" alt="Offline banner and a message marked Not sent with a resend button beside the bubble"> | <img src="screenshots/chat-delete.png" width="200" alt="Confirmation dialog: Delete Android Devs? The room and its messages are removed from this device and you leave the room"> |
| Creating a room whose name is used offers to join it instead | A message that can't be sent stays marked with a resend button | Long-press a room → **Delete**, then confirm |

| Deleted account |
| :---: |
| <img src="screenshots/chat-deleted-user.png" width="200" alt="Hiking Club room: Jordan Lee's messages with Deleted user under the name, then a reply from you"> |
| Messages from a deleted account keep the name, with **Deleted user** under it |

### Without the server

See [Chat without the server](features/chat.md#without-the-server).

| Name prompt | Person menu |
| :---: | :---: |
| <img src="screenshots/chat-name-required.png" width="200" alt="Dialog: Your name, others see this name next to your messages, with the name Robin typed and Leave chat and Save buttons"> | <img src="screenshots/chat-menu-local.png" width="200" alt="Chats list with the offline banner and the person menu open showing only Edit your name"> |
| Asked the first time chat opens; **Leave chat** goes back | No account, so the menu has no sign out |

## Assistant

| Chat | Search from another tab | Find at an address |
| :---: | :---: | :---: |
| <img src="screenshots/assistant-chat.png" width="240" alt="Assistant chat box open over the Countries list with a greeting and suggestion chips"> | <img src="screenshots/assistant-search.png" width="240" alt="Asked 'help me look for business starting with ab' on Countries; Business opened with 'ab' in its search field"> | <img src="screenshots/assistant-find.png" width="240" alt="Asked 'find business of pizza at location 500 Howard Street'; Business moved to that address and the reply lists the pizza places"> |
| Tap the chat button; starter chips suggest what to ask | Opens the right tab and runs the action there | Moves Business to the address, applies the category and name text, and replies with the matches |

| With the keyboard | Open videos without autoplay |
| :---: | :---: |
| <img src="screenshots/assistant-keyboard.png" width="240" alt="Chat box with the keyboard open; its top stays in place and the input sits just above the keyboard"> | <img src="screenshots/assistant-videos.png" width="240" alt="Asked 'open videos without autoplay' on Countries; Videos opened with the autoplay chip off and the reply 'Opened videos with autoplay off.'"> |
| The box keeps its top edge; only its bottom follows the keyboard | Switches to Videos, saves autoplay off (the chip turns off) and replies |
