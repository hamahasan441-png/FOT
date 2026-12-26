# Dukascopy JForex and binary options on Android

Examined on 2026-12-24 in the build environment. No account was used, no server of an account was asked, and no part of
the SDK is in this repository or in the app.

## Decision

| | State in the app | Why |
|---|---|---|
| JForex inside the app: login, prices, account, orders | **Blocked** | No licence for use inside another app was found, and nobody has tried it on a phone with an account |
| Binary options: every function | **Not supported** | Dukascopy publishes no interface for applications |
| Orders with real money | **Off** | FOT has no path for them |
| Live and past prices from the SDK that the owner downloads into the app (demo accounts) | Built, **not tested on a phone** | V5-DEC-14 |
| Live prices from the JForex bridge that the owner runs in Termux | Built, **not tested with an account** | V5-DEC-13 in `fot-v5/11_DECISIONS_REQUIRED.md`, `services/jforex_bridge/README.md` |
| Past ticks and bars from Dukascopy files | Works | The owner imports files that they have (`PHASE04_BI5_ZIP_IMPORT.md`) |

`BrokerAdapter` is the edge between the app and a broker. `JForexAdapter` and `DukascopyBinaryAdapter` say for each
function whether it is available and why not, and `connect()` gives a reason instead of a session. A permission or a new
broker changes only the class behind this edge. Settings > System status shows the same text.

Live prices came later on the same day, on request of the owner. The SDK stays outside the app: the owner downloads it from
the bank and runs it in Termux on the phone. It needs no VPS, no computer and no server of FOT.

## What was measured: JForex SDK 3.6.51

Source: the public Maven repository of Dukascopy, last update 17 October 2025. The package is `DDS2-jClient-JForex`, API
2.13.99.

| Question | Finding |
|---|---|
| What is it? | The whole desktop client. Its description is "DUKASCOPY client application", with charts, a text editor, a docking window system and a login form |
| Size | 49 files, 41 MB. As Android code 28 MB, more than the whole release file of FOT (19.6 MB) |
| Can it be turned into Android code? | Yes. D8 for Android 8 and later finished without an error |
| Does it need classes that Android does not have? | Yes. From the class that connects, 332 such classes can be reached: Swing, AWT, `java.beans`, `javax.management`. The public interface `IClient` itself returns a `java.awt.image.BufferedImage` for the captcha |
| Does it start without them? | In part. On a Java without the desktop module the client is created and `connect()` gets as far as the first network call. Its log library fails, because `java.beans` is missing. Later, on a phone (2026-12-26), the login ended when the client built its transport and asked for `java.lang.management`. FOT now points such names at stand-ins of its own before D8 (`SdkRewriter`, V5-DEC-14) |
| What happens after the login server answers? | **Not known.** That needs an account |
| Native code | Only in JNA 3.5.0, for Windows, macOS and Linux. None for Android |
| Licence | None in the package, in the files or in the project description. The page of the API describes a connection of "customer systems" |
| Login | `connect(address, user, password)`, and with a PIN for real accounts. The captcha is a picture |

So it is not shown that JForex can never run on a phone. It is shown that it is a desktop program, that parts of it cannot
work there, and that a permission is missing before anything of it may be shipped.

## Other official ways

- **FIX API.** FIX 4.4, "for professional market participants", FX only, by agreement with the bank. An app could speak it
  without the SDK. It needs a contract of the owner. The connection details were not public.
- **JForex for Android.** An app of the bank. It offers no interface to other apps.

## Binary options

The pages of the bank describe up/down and touch contracts, from 1 USD, with a time from minutes to hours and at most to the
end of the trading day. A won contract typically pays 70 to 90 percent. A price exactly at the strike is lost. The client can take a
lower payout for a refund of a part of the premium. They run on the desktop and mobile platforms of the bank. No interface for
applications is described, and the bank refuses the product in some countries.

FOT therefore connects nothing. It has a study of its own, `BinaryContractStudy`, which Master AI reaches as the tool
`StudyBinaryContract`:

- It uses the signals of a ready strategy and none of the assumptions for FX orders: no stop, target, size or spread.
- The strike is the first price after the closed bar of the signal. The contract settles on the close at its expiry.
- The payout is an input without a default. Past payouts are not published, so the app never shows one of its own.
- A missing price at the entry or the expiry leaves the contract out. A tie is lost. One contract is open at a time.
- The share of won contracts is compared with the share that the payout needs, by an exact binomial test, and both halves
  of the bars must agree. Below 100 contracts there is no answer.
- Bars are not the quotes of a binary platform, and the study says so.

## What would change the decision

1. A written permission of Dukascopy to ship the SDK or parts of it.
2. A demo account of the owner, for a test on a phone.
3. Or a FIX contract of the owner with Dukascopy.
