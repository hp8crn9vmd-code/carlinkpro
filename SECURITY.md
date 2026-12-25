# Security policy

## Report a vulnerability

Use [private vulnerability reporting](https://github.com/hp8crn9vmd-code/carlinkpro/security/advisories/new). Do not open a public issue for a vulnerability. If the form is unavailable, open an issue that only asks for a private contact.

Say which version or commit is affected, what an attacker gains and how to reproduce it with a bench receiver. Never include a real PIN, key, vehicle identifier or unredacted capture.

Fixes go to the latest version only. The project is experimental and gives no response-time guarantee.

## What the library protects

- **Pairing.** Both sides prove knowledge of the PIN and sign fresh P-256 agreement keys. A wrong proof ends the session and is never retried.
- **Stored trust.** Records hold only the head unit's public key, encrypted with AES-GCM under your Android Keystore key and bound to the receiver, transport, signer and client. A damaged or swapped record is refused, not re-paired.
- **Secrets in memory.** PINs, client ids and session keys are wiped after use. Neither they nor raw packets appear in diagnostics.
- **Input.** Frame sizes, channel ids and services are bounded and checked. Unexpected ones end the session.

## What the host app must do

- Return a grant only for a head unit the user picked. A discovered device or an attached accessory is a candidate, not proof of identity.
- Keep keys in Android Keystore, and never log, export or hard-code a PIN.
- Ask for fresh screen-capture consent each time, and end capture when the user stops it.
- Treat touches as untrusted input. They can arrive unencrypted on the observed profile, so use a trusted link.
- Use the debug routes on the bench only, and remove the `adb reverse` forward afterwards.
