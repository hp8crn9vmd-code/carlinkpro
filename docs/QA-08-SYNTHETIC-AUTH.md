# QA-08 — Synthetic authentication boundary checks

Use only disposable synthetic identities and a local test peer. Test success, wrong proof, damaged signature, result rejection, missing fields, incompatible modes, consumed attempts and 12 cross-attempt replays. Existing full engine regression includes PairingTest (expiry, denial, identity substitution, transport binding, tampered records and single use). Both must pass. No physical OEM authorization claim, no real credentials, no runtime changes.
