# QA-09 — Authenticated session envelope

Use synthetic AES keys only. Verify standard AES-GCM known-answer and RFC5869 HKDF vectors, HKDF bounds, 112 payload round trips and independent JCA decryption, malformed lengths, truncated/trailing data, modified IV/tag and wrong key rejection. The envelope codec alone does not track replay; distinguish envelope integrity from session-level replay prevention. No OEM credentials or physical compatibility claim. No engine or artifact hash changes.
