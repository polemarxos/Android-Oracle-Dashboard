# Add-ons for Oracle Server Dashboard for Android

An add-on is a zip with an `addon.json` and web pages. It is the same `addon.json` as [on Windows](https://github.com/polemarxos/Oracle-Server-Dashboard/blob/main/docs/ADDONS.md) with one more part, `android`, so one zip can serve both. DLLs in the zip are left out on the phone.

```json
{
  "id": "my-shop",
  "name": "My shop",
  "version": "1.0.0",
  "author": "me",
  "description": "Orders of the shop on the server.",
  "android": {
    "sdk": 1,
    "pages": [ { "title": "Orders", "file": "web/index.html", "scripts": [] } ]
  },
  "update": { "repo": "me/addons", "asset": "MyShop.zip", "tagPrefix": "my-shop-" }
}
```

- `file`: the page. It can load other files of its folder with relative addresses. Every page has an https origin of its own, with its own `localStorage`.
- `scripts`: optional files that run before the page, after `dash` is there.
- `update`: optional. A release with the tag prefix + version and the zip attached. The app looks when it opens, at most every 12 hours, and the user installs with one tap. GitHub's SHA-256 of the file is checked. For a private repository the user saves a GitHub key in the app.

To serve Windows with the same zip, add the DLL and the `entry` and `sdk` lines of the Windows guide; the phone ignores them.

## `dash`

```js
const r = await dash.run('systemctl is-active my-shop');   // { code, out, err, outB64 }
await dash.run('sudo -n systemctl restart ' + dash.quote(name));
await dash.run('cat > notes.txt', { stdin: text, timeout: 60, onOutput: t => log(t), onError: t => log(t) });
```

| Call | What it does |
|---|---|
| `dash.state` | `connected`, `server` {name, host, port, user}, `addon` {id, version}, `settings`, `secrets`, `language` |
| `dash.onChange(f)` | the connection came or went |
| `dash.run(cmd, options)` | a command on the server, in its own shell. `stdin`: text or bytes |
| `dash.http(method, url, {headers, body})` | https from the phone, without the limits of a browser: `{status, text}` |
| `dash.tcp(host, port, bytes, count)` | sends the bytes, gives back up to `count` bytes |
| `dash.openFile()` | the user picks a file: `{name, b64}` or `null` |
| `dash.saveFile(name, data)` | the user picks where: `true` or `false` |
| `dash.download(remote, name, progress)` | from the server to the phone, any size: `{size}` or `null` |
| `dash.upload(remote, progress)` | from the phone to the server: `{name, size}` or `null` |
| `dash.set(key, text)`, `dash.setSecret(key, text)` | remembered; secrets are encrypted |
| `dash.quote`, `dash.b64`, `dash.bytes`, `dash.text` | small helpers |

Calls fail with an `Error` whose message is what went wrong. An add-on never sees the key or password of the server, but its commands run with the user's login. Nothing runs once its page is closed.
