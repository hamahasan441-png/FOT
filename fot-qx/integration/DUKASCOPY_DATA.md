# Dukascopy data in FOT

Open **Settings → Market data → Dukascopy live prices**.

## Chart and history

1. On Android 8 or later choose **Inside FOT** and **Download the SDK**. The first login converts the checked JForex files into Android code. Allow several minutes.
2. Enter a Dukascopy demo login and password in FOT. After reconnecting or restarting, check for **Connected, demo account** and the timestamp of the last quote. The instruments available to the account can differ from the SDK's built-in list.
3. Choose a symbol such as XAUUSD. Under **Keep past bars for research**, choose the symbol, bar interval and period. Wait for the saved bar count before using the dataset. Markets can close, so the final count can be lower than the estimate. One-minute history is limited to 90 days in this menu to stay under 250,000 bars.
4. If the SDK fails to load, choose **Repair SDK**. FOT checks the pinned SHA-256 values, fetches only damaged or missing files and rebuilds the Android code on the next login. A connection timeout may need a network change. A rejected login needs valid demo credentials.

The [Termux bridge](../../services/jforex_bridge/README.md) handles live accounts with a picture PIN. FOT's chart reader has no order entry. The separate **Dukascopy web platform** opens the bank's own site and can place real orders. Its browser session does not sign the chart reader in or supply chart data.

## Historical files without a session

Select **Import Dukascopy files** in the same panel or open **Research → Data**. Check the symbol, venue, volume definition, licence, synthetic status and bar interval against the export. The Dukascopy shortcut starts with XAUUSD. Use only files you are entitled to use.

For a BI5 ZIP, keep the original folders. Use one symbol and one tick layout per import. The month is zero based. These two examples refer to January 31, 2024.

- The [Dukascopy daily export](https://wiki.dukascopy.com/en/development/data-export/) uses `XAUUSD/2024/00/31_ticks.bi5` with millisecond offsets from midnight UTC.
- Hourly files such as `XAUUSD/2024/00/31/13h_ticks.bi5` measure milliseconds from the start of the UTC hour.

Tick-derived bars use bid prices and quote counts. Out-of-range timestamps, invalid dates and mixed hourly and daily tick files are rejected. For CSV time zones, supported candle files and volume definitions, see [file import](PHASE04_BI5_ZIP_IMPORT.md).
