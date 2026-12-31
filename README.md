<p align="center"><img src="docs/icon.png" width="96" alt=""></p>

# Oracle Server Dashboard for Android

Shows how a Linux server is doing and tells you when something goes down. Made for a VM in Oracle Cloud, works with any Linux server that has SSH and systemd. Nothing is installed on the server. There is also a [version for Windows](https://github.com/polemarxos/Oracle-Server-Dashboard).

| Status | Something is wrong | Services | Alerts |
|---|---|---|---|
| ![Status](docs/screenshots/1.png) | ![Problems](docs/screenshots/2.png) | ![Services](docs/screenshots/3.png) | ![Alerts](docs/screenshots/4.png) |

*The server in the pictures is made up.*

## What it does

- **Status**: processor, memory, every disk, network speed, uptime, and first of all whether something is wrong.
- **Services**: list with search, start, stop, restart, the last 200 log lines. Tap the bell of the services that must always be running.
- **Alerts**, listed in the app and as notifications if you want them, once when a problem starts and once when it is over:
  - the server does not answer (two checks in a row, and only when the phone itself has internet),
  - a service with a bell stops, or crashed and came back between two checks,
  - any service goes to *failed*,
  - the server was restarted,
  - processor, memory or a disk pass the limit you set.

## Notifications

They are off until you switch them on in the Alerts tab. While they are off nothing runs once you leave the app: it looks every 5 seconds while it is open and lists the problems it finds.

While they are on, the phone also looks with the app closed, every 15 minutes, which is the shortest that Android allows, and later when the phone holds the app back. The Alerts tab asks for the permissions it needs. On Xiaomi phones switch on Autostart too.

## First connection

1. Type the public address of the server and the user (`ubuntu` or `opc` on Oracle), and choose the private key file you downloaded when you made the VM. A password works too, where the server accepts one.
2. The app shows the SHA-256 fingerprint of the server's key. Compare it with `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` on the server. From then on it refuses any other key.
3. To control services the user needs `sudo` without a password. `ubuntu` and `opc` on Oracle have it.

## Your data

The key and the password are encrypted with the phone's Keystore and are used only to log in to your server. The app talks to your server and to GitHub (for new versions). When the server does not answer it also opens a connection to 1.1.1.1, 8.8.8.8 or github.com, to see whether the phone has internet. The error log leaves out addresses.

## Build

`./gradlew testDebugUnitTest assembleRelease` with JDK 17 or newer. The connection tests start a real OpenSSH server and are skipped where there is none. Without a signing key in `keystore/` the APK is signed with your debug key.

Needs Android 10 or newer.
