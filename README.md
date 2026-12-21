# duckAssist
[![downloads](https://img.shields.io/github/downloads/diekaiju/duckAssist/total?logo=github&label=GitHub%20Downloads)](https://github.com/diekaiju/duckAssist/releases)

*This project is a fork of [gptAssist](https://github.com/woheller69/gptAssist).*

**duckAssist** is a lightweight, privacy-focused Android WebView wrapper designed specifically for [Duck.ai](https://duck.ai/) (DuckDuckGo's private AI chat service). It bridges the gap between web and native by providing advanced integration features while maintaining the core privacy principles of DuckDuckGo.

Duck.ai is entirely private and secure. It requires no login, allowing you to interact with multiple AI models (GPT-4o, Claude 3, Llama 3, etc.) without compromising your personal identity.

## Downloads

You can download **duckAssist** from:
- [F-Droid](https://f-droid.org/packages/org.duckassist.app/)
- [GitHub Releases](https://github.com/diekaiju/duckAssist/releases)

## Key Features

- 🎯 **Focused Interface**: A clean, distraction-free environment tailored for AI chat, complete with a native progress bar for page loading feedback.
- 🎙️ **Digital Assistant Integration**: Set **duckAssist** as your device's default digital assistant app. Access your AI companion instantly via your system's assistant shortcut (long-press home, swipe from corner, etc.).
- ⚡ **Auto-Voice Activation**: When launched via the assistant shortcut, the app automatically triggers the **"New Voice Chat"** feature, getting you into a conversation immediately.
- 🚀 **"Ask duck.ai" Integration**: Select text in any application on your device and choose "Ask duck.ai" from the context menu. The app will automatically launch in a dedicated window and load your query directly into the chat.
- 🌐 **Smart Link Handling**: Navigation is optimized for the AI experience. All external links clicked within the app are automatically redirected to your system's default web browser, keeping your chat session secure and focused.
- 🛡️ **Enhanced Privacy**:
    - **Session Persistence**: User data and cookies are preserved so you don't lose your settings.
    - **Automated Cache Management**: The application cache is purged whenever you leave or close the app to protect your privacy and save device storage.
- 📁 **Native File Support**: Seamlessly upload documents for AI analysis and download attachments directly to your device's Downloads folder.
- 🎨 **Custom Identity**: Features a premium new duck-themed visual identity and icon.
- ⚙️ **HTML Settings & Custom Prompts**: Configure bottom drawer panel behavior, assistant voice options, and default prompt suffixes for text ("Ask duck.ai") and document sharing separately via a custom-styled HTML settings page.
- ☕ **Developer Support Hub**: In-app developer support dialog featuring real-time GitHub release downloads, repository statistics, and direct developer support options (Ko-fi, Buy Me a Chai, PayPal).
- ⌨️ **Refined Auto-Focus**: Non-intrusive chat input auto-focus that waits for complete page readiness and respects keyboard dismiss actions.
- 🚨 **High-Visibility Banner Alert**: Integrated a custom, animated red banner overlay instructing you how to attach shared files instead of low-visibility system toasts.
- 📧 **DuckDuckGo Email Protection (`@duck.com`)**: Generate private `@duck.com` forwarding aliases using your DuckDuckGo Email API token directly in Settings or via an optional text-selection menu shortcut.
- 🌍 **Proxy Support (HTTP, HTTPS, SOCKS5h)**: Route Duck.ai traffic through HTTP, HTTPS, or SOCKS5 (remote DNS / SOCKS5h) proxies with optional `username:password` authentication.
- 💾 **Offline Saved Chats & Export**: Browse saved chats offline with KaTeX math rendering, export individual chats as `.md`, or export all chats as a `.zip` (Markdown) or clean `.json`.
- 🧹 **Auto-Delete Duck.ai Chats**: Optionally auto-delete older unpinned Duck.ai conversations after `1`, `3`, `7`, or `30` days on app launch (off by default).
- 📎 **Multi-File Upload & Smart Downloads**: Select and upload multiple files at once from the File Manager, and automatically avoid overwriting duplicate filenames when downloading.
- 👆 **Sidebar Swipe & Pinch Zoom**: Swipe left-to-right / right-to-left to open and close the Duck.ai sidebar, and choose between text pinch-zoom or standard browser viewport zoom.
- 🔒 **Lock Screen Assistant Control**: Choose whether the Assistant drawer can appear over the lock screen or prompt to unlock first (prompt-to-unlock by default).
- 🔍 **Searchable Sub-Menu Settings**: Quickly find options with a live search bar and collapsible sub-menus.

## Usage

### Ask duck.ai
1. Highlight any text in your browser, email, or messaging app.
2. Tap the three dots (overflow menu) and select **Ask duck.ai**.
3. The app will open in a separate window and load your query directly into the chat prompt.

### Digital Assistant
1. Open your Android **Settings**.
2. Go to **Apps** > **Default apps** > **Digital assistant app**.
3. Select **duckAssist**.
4. Use your device's assistant shortcut (long-press home button, etc.) to instantly launch a **Voice Chat** session.

### External Navigation
Simply click on any link or citation provided by the AI. The app will instantly launch your preferred mobile browser to view the content, leaving your AI conversation perfectly preserved in duckAssist.

### Exporting & Backing Up Data
- **In-App Export:** Open **Settings → Data & Privacy → Export All Chats** to save your conversations to `Downloads/duck.ai/` as a `.zip` of individual Markdown files or clean `.json`, or open any chat in **Saved Chats Viewer** and tap the download icon to export it as `.md`.
- **Pre-Release `adb` Access (`debuggable true`):** Pre-release builds may temporarily enable `debuggable true`, allowing users with USB debugging (`adb`) to inspect or back up app data via `adb shell run-as org.duckassist.app`. Final F-Droid/production releases set `debuggable false`.

### DuckDuckGo Email Protection (`@duck.com`)
1. Open **Settings → Email Protection (`@duck.com`)** and tap **Open Web** (or visit `https://duckduckgo.com/email` in a desktop browser) to sign in with your `@duck.com` address.
2. Copy your DuckDuckGo Email API token (from your browser's **DevTools → Network → `quack.duckduckgo.com` → Request Headers → `Authorization: Bearer <token>`**, or from Qwacky/Bitwarden) and paste it into **DuckDuckGo Email API Token**.
3. Tap **Generate Alias** to create a random `@duck.com` alias and copy it to your clipboard.
4. *(Optional)* Enable **Text Selection Menu Shortcut** (disabled by default) to add **Generate `@duck.com` Alias** to Android's text-selection floating menu alongside **Ask duck.ai**.

## screenshots

<p align="center">
  <img src="screenshot/image (1).jpg" width="30%" />
  <img src="screenshot/image (2).jpg" width="30%" />
  <img src="screenshot/image (3).jpg" width="30%" />
</p>
<p align="center">
  <img src="screenshot/image (4).jpg" width="30%" />
  <img src="screenshot/image (5).jpg" width="30%" />
</p>

## License

This application is licensed under the GPLv3.

The app uses:
- Parts from GMaps WV (https://gitlab.com/divested-mobile/maps) which is licensed under the GPLv3.

## Contributing

If you encounter any issues or have suggestions for improvements, please open an issue in the repository. Pull requests are always welcome.

## Donate

If you like duckAssist, you're welcome to send a donation. duckAssist is vibe coded in my free time bringing you the best user experience.

## Buy me a coffee

If you want to support the developer:

 [![PayPal](https://img.shields.io/badge/PayPal-00457C?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/diekaiju)
 [![Ko-fi](https://img.shields.io/badge/Ko--fi-72A4F2?style=for-the-badge&logo=kofi&logoColor=white)](https://ko-fi.com/diekaiju)
 [![Buy Me A Chai](https://img.shields.io/badge/Buy%20Me%20A%20Chai-FF813F?style=for-the-badge&logoColor=white)](https://www.buymeachai.in/diekaiju)

<script type='text/javascript' src='https://storage.ko-fi.com/cdn/widget/Widget_2.js'></script><script type='text/javascript'>kofiwidget2.init('Support me on Ko-fi', '#72a4f2', 'D6L120QPE4');kofiwidget2.draw();</script>


