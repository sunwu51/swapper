# Swapper terminal client

Requires Node.js 22+ and a terminal of at least 80 columns × 23 rows. Maven builds the Ink client and packages only dist/swapper.mjs under tui/ in swapper.jar. Run java -jar swapper.jar --tui to connect to a running agent.

From this directory run

```sh
npm ci
npm test
npm run build
node dist/swapper.mjs http://127.0.0.1:8000
```

Only the generated ESM file and Node.js are required at runtime. The CLI also accepts `--host`, `--port`, the legacy `--ws_port` and `--connect false` for offline preview. If no URL is provided the client connects to http://127.0.0.1:8000. Use a trusted test JVM. Sending Watch or Trace instruments the target. Eval executes code in the target JVM. Quitting does not remove installed transformers.

The second row lists the tools. Click the address or press Ctrl+A to edit it. Enter connects and Esc cancels. Click Reconnect or press Ctrl+R to reconnect.

Click a tab or press Ctrl+P (previous) and Ctrl+N (next) from any field, including the script editor. Each tab remembers the active field and cursor. Ctrl+T cycles forward. Ctrl+Left/Right also work if forwarded by your terminal. Esc focuses the tab bar, where Left/Right and Enter work without modifiers. Tab and Shift+Tab move between fields. Left and right change selections. Enter adds a line in a script. Ctrl+U clears a field. Click the tool button or press Ctrl+S to review a request. Confirm with y or click Confirm. Any other key cancels. Tab also reaches both buttons and Enter activates them. Clear restores the current form defaults. Reset changes the target JVM and requires confirmation.

Use KotlinPlugin to check support or request installation. Select Kotlin to reveal the optional libraries JSON field on Watch, OuterWatch, LineWatch or Exec. Changing Exec engines updates untouched templates and preserves custom code.

Drag across event text to copy via OSC 52 if supported by the terminal. Wheel over Events to scroll. Click Events or press Ctrl+G to focus logs. Up/Down scroll one line, Home jumps to the oldest retained line and End resumes live output. Esc returns to the form. Up/Down also scroll logs from single-line fields. PgUp/PgDn work anywhere outside confirmation. Set SWAPPER_MOUSE=0 to disable mouse capture for native text selection. Ctrl+L clears the event view. Ctrl+R reconnects. Ctrl+C exits.

For a short demo watch demo.DemoApplication#greet with MaxHit set to 1 and the following Groovy script, then call /hello on the demo HTTP port.

```groovy
def msg = "你好"
return msg + result
```

The terminal retains 1200 wrapped event lines. Resize before connecting since earlier lines keep their original wrap width. Drag selection copies on release without a selection highlight. Syntax highlighting and server-version negotiation are not included. Windows compatibility still needs testing.
