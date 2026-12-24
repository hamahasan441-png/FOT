# JForex bridge

Live prices of Dukascopy for the charts of FOT. This small program runs in Termux on the same phone as FOT. It logs in with
the official JForex SDK of the bank and gives FOT candles and the current offer. It has no function for orders.

FOT works without it. FOT can also download the SDK and log in to a demo account by itself, without Termux: Settings >
Market data > Dukascopy > Inside FOT. The bridge is still the way for a live account.

**State:** built and tested with a made-up market. On 2026-12-24 the owner started it in Termux, and the login server accepted
the demo account. Live prices and a live account are not confirmed yet.

## Start

1. Install Termux from F-Droid or from its GitHub releases. The version in the Play Store is another build and was not looked at.
2. In Termux:

   ```
   pkg update
   pkg install openjdk-21 curl git
   git clone --depth 1 --filter=blob:none --sparse https://github.com/hamahasan441-png/FOT.git
   cd FOT
   git sparse-checkout set services/jforex_bridge
   cd services/jforex_bridge
   ./run.sh demo
   ```

   `./run.sh live` uses a live account. The bank then shows a picture for the PIN, and the bridge asks for the code.
   The clone works only while you have access to the repository.
3. The first start downloads 49 files (42 MB), 29 of them from Dukascopy. When it stops, wait some minutes and start it again:
   the server of the bank refuses too many connections in a short time, and finished files are kept.
4. Type the login and the password of the account. The password is not shown and not stored.
5. After the login the bridge connects to the price server, which can take up to 2 minutes. Then it shows a pairing code.
   In FOT open Settings > Market data > Dukascopy, enter the code and press Connect.
6. Add a symbol, for example EURUSD or XAUUSD, and show it on the chart.

Later only `./run.sh demo` and the login are needed. The pairing code stays the same.

**Android stops programs in the background.** Set the battery use of Termux to "Unrestricted" and leave its notification
in place. To end the bridge press Ctrl+C.

## Safety

- The bridge listens on `127.0.0.1` only. Other devices cannot reach it.
- Every question needs the pairing code. It opens prices only and is no login of the bank. It is in
  `~/.fot-jforex-bridge/pairing-code`; delete the file to get a new one.
- Login and password stay in the memory of the bridge. It needs them for a new connection after a break. They are never written to a
  file and never sent to FOT.
- Every downloaded file is compared with its SHA-256 in `sdk.lock`. Another file is not started.
- The SDK is not in this repository, because it states no licence that would permit that. You get it from the bank.
- The SDK would write its talk with the login server, with keys of the session, to the screen and to a file.
  `log4j.properties` turns that off. Only warnings are kept, in `~/.fot-jforex-bridge/sdk.log`.

## Limits

- Candles are made of bid prices, as in JForex. Volume is what the bank quoted in millions, not what was traded.
- At most 20 symbols at a time, 1,000 candles for one question, and 1m, 5m, 15m, 30m, 1h, 4h and 1D.
- After a break of the line the bridge connects again. A live account can need a new PIN then. Stop the bridge and log in again.
- The address of the login file of the bank could not be reached from the build environment. It is the one that the bank
  documents for the SDK.

## Interface

`GET` only, with `Authorization: Bearer <pairing code>`, on port 47615.

| Path | Answer |
|---|---|
| `/v1/status` | State of the connection, demo or live, server time |
| `/v1/instrument?symbol=EURUSD` | Name, kind, currencies, digits after the point |
| `/v1/instruments` | Every instrument the account can see |
| `/v1/bars?symbol=EURUSD&minutes=60&limit=500` | Finished candles, the running one, bid and ask. `since` and `until` in milliseconds are optional |

A failure has a `code` and a `message`.

`test/run.sh` tests everything except the part that uses the SDK. It needs no download.
