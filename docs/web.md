# ImageOverlay Web

共通仕様は [機能仕様書](specification.md) と [複数画像仕様](multi-image.md) を参照する。Web版はSafariのシステムPiPを使用する。Android版と実装を共有するのではなく、座標・ページ・画像順序の契約を共有する。

| 仕様ID | Web初版の適用 |
|---|---|
| IMG-01, IMG-03/04 | 複数ファイル選択・追加・個別除外。最大16枚。元ファイルは変更しない。 |
| IMG-02/05, INV-STATE-01 | 選択はタブ内の一時状態。読み込み失敗またはキャンセルは旧選択を維持。画像保存・永続権限は対象外。 |
| EDIT-01, EDIT-03〜05, INV-EDIT-01/03/04 | 正規化クロップ、各軸10%以上、ページ1〜16、分割線順序、重なり0〜50%、同じ丸め規則で非空の出力。編集対象と表示ページは独立。 |
| EDIT-02 | プレビュー専用のピンチズームは後続対応。 |
| MULTI-01〜03 | ファイル入力の順序を採用。名前・サイズ・更新日時で同一選択の重複を除く。矢印で並べ替え、個別除外、画像をまたぐページ送り。各画像の編集を保持。 |
| MULTI-04〜07, SET | 縦連結モード・永続化・マイセットは対象外。 |
| OVL-01/02/06, INV-OVL-02 | 「表示」1回で準備からPiP開始まで実行。ブラウザが新しい利用者操作を要求する場合のみ、準備済み動画を保持して同じ「表示」の再タップを案内する。実PiPイベントで状態を更新。停止時は世代を無効化し、MediaStream・動画URLを解放する。 |
| OVL-03〜05/07 | OSのPiPの移動・サイズ制約に従う。アプリ独自の透明度、タッチ透過、枠線、PiP内の独自UIは提供しない。複数ページの動画方式ではOS標準の10秒送り・戻しでページを移動する。動画の縦横比は開始ページに固定し、異なる比率は黒余白で補う。非対応環境・Live方式ではページ変更後に「表示」で再開する。 |
| LOC | 日英切替。再読み込み後は端末言語。 |
| SEC-IMG | ファイルサイズ64MiB、各辺65,536px、総画素1億、表示出力2048px以内。デコード後に寸法を検査するためデコード時のメモリ上限は保証しない。Androidのバイト署名検査・URI権限規定はWebには適用しない。 |

## 実装とテスト

- `web/src/geometry.ts`: Android PageLayoutと同じ整数端点・重複行規則。
- `web/src/app.ts`: ファイル選択、画面の一時状態、Canvas描画、WebCodecs / MediaRecorder / captureStream、PiPのライフサイクル。
- `web/src/page-video.ts`: 複数ページ用のAVC MP4を生成する。1ページ10秒、2fps、全サンプルがキーフレーム。各ページのIDRを繰り返し、中央の時刻から一時停止状態で表示する。動画データは128MiBまで。AVCエンコード非対応・容量超過時は従来の単一ページ動画に戻る。
- 画像の永続化・アップロードは行わない。Object URLを画像ごとに所有し、個別除外・終了時に解放する。
- 単一ページの録画は約4秒。複数ページはブラウザ内で順にエンコードする。「表示」から自動開始を試み、利用者操作の制約で拒否された場合は同じボタンで再試行する。Liveは実験的。対応しないブラウザはエラーを表示する。
- `npm test` で共通ジオメトリの回帰を検証する。検証ワークフローでは本番と同じVite出力をHTTPで配信し、Playwrightで合成画像の選択、編集、分割・ページ送り、並べ替え、削除、表示の自動開始・再タップ・停止（PiP APIを模擬）、外部ネットワーク要求がないことを確認する。
- 固定サイズの事前生成AVC MP4でiOS 27実機の1→2→3→2と静止保持を確認済み（Device Farm run da65c6bf-bdf0-4453-a171-a5a94e640049）。本実装のブラウザ内エンコードおよびPiP開始は別途実機確認が必要。
- PiPの基本方式は [experiment/ios-pip](https://github.com/0divideerror/ImageOverlayAndroid/tree/experiment/ios-pip/experiments/ios-pip/web) で検証済み。

### 初版の実機検証（2027-01-02 JST）

- AWS Device Farmの物理iPhone 18 Pro Max（iOS 27.0、Safari）で `d15136e` のVite本番JS/CSSを検証し、テストは成功した。
- Device Farmの写真ピッカーが不安定なため、[検証専用ページ](https://github.com/0divideerror/ImageOverlayAndroid/tree/150ae3d5e9d77bf0f82dc9e3d423c49b41c588a7/devicefarm-web-preview) から合成PNG2枚を標準のFileListへ投入した。本番コードの読み込み処理・ページ分割と重なり設定・録画・PiP開始/停止・ページ送りを利用し、検証専用コードは配布しない。
- 1枚目を2ページに分割して全3ページとなること、Settings上で5・20・60秒後も画像が見えること、停止後に2枚目へ切り替え再表示できることをスクリーンショットと画素判定で確認した。
- OSの写真ピッカー自体、実機上のドラッグによるトリミング、60秒を超える表示、他のiOSバージョンは未検証。通常の更新はCIで回帰検証し、PiP・動画生成の変更やiOSメジャー更新時は実機確認する。

## 技術構成と依存関係管理

- Node.js 24、Vanilla TypeScript（strict）、Vite。React等のUIフレームワークと実行時npm依存は持たない。Canvas、MediaRecorder、PiPなどブラウザ標準機能を使用する。
- 開発依存はTypeScript、Vite、Prettier、Playwrightのみ。バージョンを固定し、`web/package-lock.json` をコミットする。`.npmrc` でバージョン固定、インストール時のライフサイクルスクリプト無効化、Node.jsのバージョン制約を設定する。
- `npm ci` でロック済み依存を再現。CIは開発依存も含め `npm audit --audit-level=low --package-lock-only` を実行し、検出や監査失敗時は検証を失敗させる。main上でも日次監査する。
- Dependabotは `/web` のnpm依存を日次で確認し、develop向けに更新PRを作る。既存のAndroid向け自動マージ許可リストへWeb依存を追加しない。Webの更新は監査・型検査・ビルド・ブラウザテスト成功後にレビューする。
- 配布はViteの `dist/` のみ。相対URLと厳格なCSPにより、Pagesのサブディレクトリで動作する。画像のアップロード機能、外部CDN、外部通信を追加しない。監査の成功は既知の依存関係の脆弱性検出結果であり、安全性全体を保証するものではない。

### ローカル開発

```sh
cd web
npm ci
npm run format:check
npm test
npm run audit
npm run build
npm run preview
```

本番相当の検証には `build` と `preview` を使用する。開発サーバーもループバックのみにバインドする。ブラウザテストは `npm exec -- playwright install chromium` の後、別ターミナルで `python3 -m http.server 8123 --bind 127.0.0.1 --directory dist` を起動し `npm run test:browser` を実行する。

## リポジトリと配布

- `android/app/`、`android/ui-driver/` はAndroidモジュール。ルートのGradle設定から論理プロジェクト名を維持して参照する。ルートの `scripts/`、`e2e/`、`formal/` は既存検証基盤。
- `web/` はWebアプリ。ルート `docs/` とLICENSEは両版で共通。
- Android CIの既存必須チェック、署名、配布条件は変更しない。初回のディレクトリ移設は全検証対象。
- **移設PRのマージ前に、main上の信頼済み署名ポリシーが新旧の候補ビルドファイルパスを扱えることを確認する。** mainの旧ポリシーでは移設後のdevelopプレビューの署名が失敗するため、信頼済みポリシーの先行反映が必要。署名を省略して公開しない。
- 共通のWeb検証ワークフローを既存Android CIからも呼び出す。Webや共通仕様に関係するPRでは `ui-test` の必須ゲートにWeb検証を含め、AndroidだけのPRではWeb検証を省略する。developへのpushと手動ディスパッチではWebも検証する。既存のAndroidの必須判定は緩和しない。
- Web CIはmainへのWeb関連変更、手動実行、日次監査で動作する。mainのpushまたは手動実行で検証成功し、最新mainであることを確認した場合のみ公式サイトリポジトリの専用 `web/` サブツリーを `dist/` で更新する。日次監査では公開しない。Androidの署名済みAPK・メタデータは触らない。既存Pages公開と同じconcurrency groupを使う。
- Web CIは署名鍵を使用しない。Pages用トークンは公開ジョブだけで使用。初回公開の確認後に公式サイトのWeb導線を追加する。
