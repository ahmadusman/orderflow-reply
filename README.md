# OrderFlow Reply (Android)

Your own WhatsApp auto-reply app for restaurants on OrderFlow. It runs on the
restaurant's own phone, reads **incoming WhatsApp messages**, asks your OrderFlow
server what to say, and sends the reply straight back into the chat — using
WhatsApp's own inline *Reply* action. **No ads, no license locks, no WhatsApp
modification, no official WhatsApp API required.**

It is the restaurant's own property: open Kotlin source you can change freely.

---

## How it works

1. Android lets an app with **Notification Access** read other apps' notifications.
2. When a customer messages the restaurant on WhatsApp, this app reads that
   message from the notification.
3. It POSTs `{ vendor, sender, message }` to your **OrderFlow webhook**.
4. OrderFlow replies with text (order status, ETA, menu/hours/location, etc.).
5. The app types that text into WhatsApp's built-in *Reply* box and sends it.

```
Customer → WhatsApp (restaurant phone) → OrderFlow Reply → OrderFlow webhook → reply back
```

---

## Build it (Android Studio — ~5 minutes)

1. Install **Android Studio** (free).
2. **File → Open** this folder (`orderflow-reply`). Let Gradle sync; it will
   download the Android SDK bits it needs.
3. Plug in the restaurant phone (USB debugging on) or use an emulator.
4. Press **Run ▶**. To hand out an installable file instead, use
   **Build → Build APK(s)** and share the generated `app-debug.apk`.

> Min Android version: 8.0 (API 26). Works on effectively every phone in use.

---

## Set it up on the phone

1. Open **OrderFlow Reply**.
2. Fill in:
   - **Webhook URL** – your OrderFlow backend function URL
     (e.g. `https://<your-app>.base44.app/functions/whatsappAutoReply`).
   - **API key** – the key you set in OrderFlow (see the webhook setup).
   - **Vendor / restaurant id** – that restaurant's id in OrderFlow.
   - **Cooldown** – seconds before it will auto-reply to the same chat again
     (20 is fine; stops reply loops).
3. Turn **Auto-reply enabled** on, tap **Save & start**.
4. Tap **Test webhook** — you should see a sample reply come back.
5. Tap **Grant notification access** and switch on *OrderFlow Reply*.
6. Tap **Allow background (battery)** so Android doesn't kill it.

That's it. Keep WhatsApp installed and signed in on that phone.

---

## Good to know / limits

- WhatsApp notifications expose the **contact name or number**, not always the
  phone number. So the webhook is built to answer by **order number first**
  ("reply with your order number"), and by phone number when the chat is an
  unsaved number. This is the same limitation every on-phone tool has.
- It only answers **1:1 chats**, never groups.
- One phone replies for one WhatsApp account. Run one phone per branch.
- Keep the phone charged and online. Battery optimisation must be off for it.
- This is a convenience bot — it never takes payments or confirms orders; it
  reports status and answers common questions. A "talk to a person" message
  tells the customer a human will follow up.

---

## Zero running cost

This uses a normal WhatsApp account on a normal phone — **no WhatsApp Business
Cloud API, no per-message fees, no Meta business verification, no provider.**
The only cost is a phone + SIM + internet per branch, which restaurants already
have. That's the whole point: it's the affordable path for small restaurants.

## Keep the WhatsApp number healthy

1. **Respond, don't blast.** Auto-replying to customers who messaged *first* is
   normal conversation and low-risk. Sending bulk unsolicited messages from the
   same number is what gets numbers banned — don't use this number for mass
   marketing. The reply cooldown already keeps things sane.
2. **Use the WhatsApp Business app** (free, `com.whatsapp.w4b`) on the restaurant
   phone — it adds greeting/away messages, labels and a catalog. This app already
   supports it (the "include WhatsApp Business" option is on by default). Keep the
   phone charged and online.

## Security: vendor is bound to the API key

Every request the app sends carries this phone's `vendor` id **and** `api_key`.
The OrderFlow webhook rejects the request (HTTP 401) if the key doesn't match
that vendor's key — so a misconfigured or copied app can never read another
restaurant's orders.
