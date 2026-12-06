# InstantGameClipper

**録画ボタンを押す前に起きた、あの30秒を残す。**

InstantGameClipperは、ゲームのナイスプレイや珍しいバグに気づいた**あと**から、直近約30秒をMP4に保存できるAndroidアプリです。ゲーム画面に浮かぶ **CLIP** ボタンで保存し、そのまま共有できます。

*Instant replay for Android games. Start buffering before you play, then tap **CLIP** to save and share the last ~30 seconds as an MP4, with internal game audio when supported.*

## APKをダウンロード / Download

**[Android用APKをダウンロード（GitHub Actions）](https://github.com/Xyngwie/com.instantgameclipper/actions/runs/45956045935#artifacts)**

1. GitHubにログインし、**Artifacts** の **app-debug** をダウンロード。
2. ZIPを展開し、Android端末で `app-debug.apk` を開いてインストール。

Android 10（API 29）以上。これは **v0.1.0のデバッグビルド** で、Google Play配布版ではありません。2026年11月27日のCIビルドは成功。Actionsのダウンロードにはログインが必要で、この成果物は2027年2月25日に期限を迎えます。

*Android 10+. Sign in to GitHub, download **app-debug** under **Artifacts**, and unzip it to get `app-debug.apk`. This is a debug build; the CI artifact expires on February 25, 2027.*

## 使い方

1. アプリで「開始」を押し、Androidの画面収録を許可する。
2. ゲームを始め、残したい場面のあとで **CLIP** をタップ。アプリ内の「直近30秒を保存」からも保存できる。
3. MP4は `Movies/InstantGameClipper/` に保存。保存後の共有メニューから送れる。

起動直後はバッファが空なので、数秒待ってから保存してください。内部音声は収録を許可しているアプリに限られます。

## 仕組み

- Kotlin / Jetpack Compose。MediaProjectionで画面を取得し、録画中はフォアグラウンドサービスと通知が動きます。
- 画面（H.264）と対応する内部音声（AAC）の直近最大40秒分を、メモリのリングバッファに保持。保存するまで録画ファイルを作りません。
- CLIPを押すとキーフレームに合わせて、直近約30秒を再エンコードせずMediaMuxerでMP4にまとめます。

| Androidの許可 | 使い道 |
| --- | --- |
| 画面収録 | 画面キャプチャ |
| 通知 | 録画中の常駐通知 |
| 他のアプリの上に表示 | ゲーム上にCLIPボタンを表示 |
| 録音 | AudioPlaybackCaptureによる内部音声の取得 |

## 開発者向け

- パッケージ: `com.instantgameclipper` / minSdk 29 / targetSdk 34
- [ソースからビルドする](BUILD.md) · [CIの実行結果](https://github.com/Xyngwie/com.instantgameclipper/actions)
- 画面回転・解像度変更への追従や、Playストア向けの配布は未対応。
