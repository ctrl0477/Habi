# Habi

Habi is a private, offline to-do list for Android whose reminders wait until they make sense. "Brush teeth after lunch" can stay quiet until you've eaten *and* you're home.

It's an early test version. A calendar, statistics, more conditions and custom themes are planned.

**[Download the latest version](https://github.com/ctrl0477/Habi/releases)**

## What it does

- Daily to-dos that refresh each day.
- Reminders that wait for conditions: another to-do is ticked off, or you're at home.
- A cutoff, so a lunch reminder doesn't turn up at night.
- A Report that explains why each reminder did or didn't arrive.

## Privacy

Habi doesn't ask for Android's internet permission, so Android prevents it from sending your data anywhere. Everything stays in a database on your phone. Location is optional and is used only while a reminder is waiting for you to get home.

## Requirements

Android 13 or newer. Google Play services aren't needed.

## Building

Use JDK 21 and the Android 17 SDK (API 37), then run:

```
./gradlew testDebugUnitTest assembleDebug
```

## Licence

[MIT](LICENSE). See [CREDITS.md](CREDITS.md) for the work Habi builds on.
