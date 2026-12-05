# Our Home — Android Shared Family Edition v0.4

Our Home is a household expense ledger with an Android WebView shell. This version adds a real Supabase authentication/database integration to the local-first UI. It is not connected to a cloud project until the owner completes the one-time setup in `CLOUD-SETUP-NO-CODING.txt`.

## What v0.4 includes

- Our Home forest-green/gold branding and launcher icon.
- Household spending dashboard and budget display.
- Grocery and shopping bills with multiple line items, quantities, units, and unit prices.
- Daily milk entries with configurable Rs/kg rate and automatic quantity × rate totals.
- Bike/car petrol entries with litres, rate, vehicle and optional odometer.
- Monthly comparison: common items, new items, and items not bought this month.
- Activity history and CSV, JSON, Word-compatible and print-to-PDF export.
- Ammi-friendly larger controls and Android speech recognition using `ur-PK`; extracted text must be reviewed before saving.
- Local-first record entry and a persisted queue for offline edits after a cloud household has been connected.
- Supabase email/password accounts, owner/admin/member/viewer roles, one-use join codes, PostgreSQL Row Level Security, per-household data isolation and Realtime subscriptions.
- Android WebView Asset Loader serves the bundled app at a secure HTTPS app origin for cloud requests.
- GitHub Actions workflow to build the APK in the cloud; no Android Studio or Android SDK is needed on the owner's laptop.

## What shared mode does

Each family member signs in with their own account. An owner creates the shared household and generates a one-use invite code for each person. The invited person creates their own account and joins using the code. Expenses, item rows, monthly settings, and activity records are stored under the same household ID. While the app is open and connected, Supabase Realtime updates the other members' views.

The app stores a local working copy. When a previously connected device goes offline, new edits are queued and sent after reconnecting. A phone cannot send instant updates to other phones while it has no internet connection.

## Required one-time setup

1. Create your own Supabase project.
2. Run `supabase-schema.sql` once in Supabase Dashboard > SQL Editor. This creates the tables, helper RPCs, Row Level Security policies, and Realtime publication entries.
3. Copy the Project URL and the publishable key (or legacy anon key) from Project Settings > API.
4. Build/install the APK, then enter those two values in Settings > Shared family cloud.
5. Create the first account and household. Invite other family members with one-time codes.

See `CLOUD-SETUP-NO-CODING.txt` for exact browser-only steps.

## Security

- The Android app uses AndroidX WebView Asset Loader and only the Supabase publishable/anon key. Never include a `service_role` key or database password in the APK.
- RLS is enabled on all household tables. Access is restricted by authenticated household membership.
- Owners/admins can invite people. Members can add records and edit their own records. Viewers are read-only. Owners/admins can edit all records.
- Each login is limited to one household. Member accounts are individual; do not share one password between family phones.
- Keep JSON backups. The free service tier does not provide unlimited retention or an independent backup guarantee.

## Not yet included

- Receipt photo upload/OCR and automatic line-item extraction.
- Background push notifications while the app is closed. Current live updates/toasts are received while the app is running.
- Admin UI to remove an existing user or change their role after joining.
- A dedicated conflict-review UI for the same expense being changed concurrently on two devices. For a same-record offline conflict, a later synchronized update may replace an earlier one; check the activity history and keep backups.

## Build

Use `BUILD-APK-NO-INSTALL.txt`. GitHub Actions installs Java/Android SDK/Gradle on a hosted runner, builds `app-debug.apk`, and attaches it as a workflow artifact. The source repo must include the hidden `.github/workflows` directory. Minimum Android version is 10 (API 29). This is a sideload/debug build for personal household use, not a Play Store release.

## Provider limits

Supabase's current Free plan is $0 with quotas (including 500 MB database, 1 GB storage and 2 million Realtime messages per month) and may pause projects after one week of inactivity. Check current terms/quotas at https://supabase.com/pricing before relying on it.
