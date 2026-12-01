<h1><img src="docs/assets/dsu-extended-icon.svg" width="48" height="48" align="absmiddle" alt=""> Dsu Extended</h1>

Dsu Extended is an Android app for installing, inspecting, and managing Generic System Images (GSIs) through Android's Dynamic System Updates (DSU) framework. It supports Root, Shizuku, Dhizuku, and ADB script modes.

[Download APK](https://github.com/kerneldroid/Dsu-Extended/releases/latest) · [User Wiki](https://github.com/kerneldroid/Dsu-Extended/wiki) · [Verify a release](docs/releases.md) · [Contributors](HELPED.md)

## Get started

1. Install the release APK on a device running Android 10 (API 29) or later with Project Treble and dynamic partitions.
2. Open **Dsu Extended** and grant access to a working folder when prompted.
3. Choose an installation mode (Root, Shizuku / Nightzuku, Dhizuku, or ADB script), select a GSI image (`.img`, `.img.gz`, `.img.xz`, or `.zip`), review the pre-install compatibility report, and start installation.

See the [User Wiki](https://github.com/kerneldroid/Dsu-Extended/wiki) for privilege mode details, partition management, boot safety, and troubleshooting.

## Features

- **Flexible privilege modes:** Works with Root (built-in `IDynamicSystemService` installer), Shizuku / Nightzuku, Dhizuku, system-app mode, or generated ADB scripts.
- **Pre-install compatibility check:** Reads the image without modifying the device, checks Treble, dynamic partitions, ABI, Android SDK/VNDK cross-version support, and free storage, and reports explicit risks before writing.
- **Partition manager & read-only inspector:** Add, replace, export, or delete DSU backing images and inspect installed GSI partitions (metadata, file tree, and file export) with root access.
- **Safe reboot controls & widget:** Distinguishes one-shot and sticky DSU boot modes, requires double confirmation before sticky reboots, and provides a home-screen widget.
- **GSI-focused diagnostics:** Captures filtered DSU/GSI logcat, kernel (`dmesg`, `last_kmsg`, `pstore`), and session snapshots for faster troubleshooting.

## Screenshots

<details>
<summary>Install, Partitions, Inspector, and Logs</summary>

| Install | Partitions | Inspector | Logs |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/install.webp" width="180" alt="Install screen"> | <img src="docs/images/partitions.webp" width="180" alt="Partitions screen"> | <img src="docs/images/inspector.webp" width="180" alt="Inspector screen"> | <img src="docs/images/logs.webp" width="180" alt="Logs screen"> |

</details>

## Build from source

Use JDK 21 and Android SDK Platform 37. The Gradle wrapper builds the debug APK and runs the JVM unit test suite.

```sh
git clone https://github.com/kerneldroid/Dsu-Extended.git
cd Dsu-Extended
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Contributing

- Use [Issues](https://github.com/kerneldroid/Dsu-Extended/issues) to report a reproducible bug or propose a focused improvement.
- See [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.

## License

Licensed under the [Apache License 2.0](LICENSE).

## Credits

- **Main Developer:** [@kerneldroid](https://github.com/kerneldroid)
- **Original Fork Author:** [@senodroid](https://github.com/senodroid)
- **Partition Manager inspiration:** [DSU-Sideloader-Plus](https://github.com/yangFenTuoZi/DSU-Sideloader-Plus) by [@yangFenTuoZi](https://github.com/yangFenTuoZi)
- **Contributors:** See [HELPED.md](HELPED.md)
