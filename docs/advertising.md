# Advertising on your TV

**Ads are off by default.** You can use OwnYourTV without ads or an account. The app only requests ads
after you choose Light, Balanced or Increased, confirm you are 18 or older and accept the
[Viewer Terms](https://my.ownyourtv.com/terms).

Every build includes our [proprietary advertising SDK](../LICENSE-SDK.txt). It handles ads, accounts and
earnings and shares the launcher's permissions. Its source code is private.

## What you see

Home can show one sponsored tile or banner at a time. Highlighting it may play a silent preview. Select it to
see details. The TV can load ads in the background while you use another app.

On supported TVs, Balanced and Increased also enable a sponsored screensaver across the TV. It starts
after five minutes of inactivity on Balanced or three minutes on Increased. Press any button to dismiss it.
Choosing Light or Off restores your previous screensaver settings.

## Off

Choose **Off** in Launcher settings or on the Earnings page at any time. This removes sponsored content,
stops ad requests and ad reports, and leaves your earnings intact.

Turning ads off keeps your guest profile or account connected. Each time Home opens, the TV still checks
your account status and earnings. Device eligibility checks can continue too.
[Update checks and usage reports](updates.md) run even if you've never enabled ads.

## What leaves the TV

- **Setup and eligibility.** We receive your age confirmation, the terms you accepted, your language and
  details about the app, TV and Android version. Where available, Android provides device security
  information and certificate identifiers that can help us recognise a returning TV and prevent abuse.
- **Accounts and earnings.** The TV identifies your guest profile or account and sends its time zone so we
  can show earnings by local day. If you link an account, you enter your email on your phone. Your email
  may briefly appear on the TV, and anyone using that TV can open Earnings.
- **Ad selection.** Ad requests include the TV's Android ID, viewer or installation identifiers, TV make and
  model, software version, language, ad level and placement. We use these to select ads, limit repeats,
  check for invalid activity and credit earnings.
- **Ad measurement.** We record when an ad appears, when you highlight it or open its details, and how far
  a video plays. Advertisers receive aggregate results. If you follow a QR link on your phone, we may count
  the visit. The advertiser's privacy policy applies on its site.
- **Internet connections.** Our servers see your IP address and use it to estimate your location for ad
  delivery. A server hosting an ad's images or video also sees your IP address when the TV loads them.

We do not receive your installed app list, Wi-Fi name or viewing history from other apps.

## What stays on the TV

The app keeps your sign-in information, ad preferences, previous screensaver settings, downloaded ad images
and reports waiting to be sent. It does not save your recovery code.

Before clearing app data or uninstalling, choose **Off**, link an account or save your recovery code privately,
then [restore the TV's original home screen](../README.md#restoring-your-tv) and check that it works.
Otherwise you could lose access to guest earnings or leave the TV without a working home screen.

## Permissions

The SDK uses internet and network access to load ads and send reports. Android's foreground service
permissions let it prepare ads in the background. The launcher uses location permission to display your
Wi-Fi network name. The SDK does not use that permission to locate you.

The installer attempts to grant `WRITE_SECURE_SETTINGS`, which allows changes to system-wide TV settings.
The SDK uses it to switch the screensaver and adjust its start time. Without it, the launcher still works
and the sponsored screensaver stays off.

## Build types and eligibility

The [official download](https://ownyourtv.com/install/) and a [verified rebuild](../README.md#reproducible-releases)
of that release have the same eligibility for ads and earnings. Community builds and modified apps are
ineligible for revenue sharing. Ad availability and earnings depend on eligibility and advertiser demand.

[Privacy Policy](https://my.ownyourtv.com/privacy) · [Viewer Terms](https://my.ownyourtv.com/terms) ·
[Accounts, withdrawals and recovery](https://ownyourtv.com/faq/)
