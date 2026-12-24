# Security Specification (Payload-First TDD)

## 1. Data Invariants
1. All backup documents (`meta/state`, `files/{fileId}`, `updates/{updateId}`) under `/users/{uid}` and `/vaults/{vaultId}` contain PII (phone numbers, SMS bodies, call history, contacts) and MUST be strictly isolated to authenticated owners or explicitly paired readers.
2. Every read and write operation requires an active Firebase Auth session (`request.auth != null`), supporting Google Sign-In on Web and automatic Anonymous Auth on Android devices.
3. Paired vaults (`/vaults/{vaultId}`) isolate secrets: `list` on `/vaults` and `/vaults/{vaultId}/readers` is always denied, and reading `/vaults/{vaultId}` or its subcollections requires being `ownerUid` or an existing `/vaults/{vaultId}/readers/{request.auth.uid}` document.
4. Becoming a vault reader (`/vaults/{vaultId}/readers/{readerUid}`) requires matching `request.auth.uid == readerUid` and providing the exact high-entropy `joinSecret` stored on the parent `/vaults/{vaultId}` document.
5. Every document write enforces exact required and allowed field sets (`hasAll` + `hasOnly`), strict types, bounded string lengths, and server-verified timestamps (`request.time`).
6. `files` and `updates` are append-only (`allow update: if false`), preventing retroactive tampering of synced logs, and vault readers can never write or delete vault data.
7. Owner/admin privileges come exclusively from `/admins/{uid}` (client-read-only, managed via Firebase Console/Admin SDK) or the verified bootstrapped admin email (`email_verified == true`). Regular users can never grant themselves admin rights or list `/profiles`.
8. `/profiles/{uid}` stores only `uid`, `username`, `phoneNumber`, `createdAt`, and `updatedAt` — passwords are NEVER stored or exposed in Firestore.

## 2. Adversarial Payloads ("Dirty Dozen")
1. Unauthenticated read on `/users/userA/meta/state` or `/vaults/vault1/meta/state` -> `PERMISSION_DENIED`
2. Cross-user read by non-reader `userB` on `/vaults/vault1/updates/upd1` -> `PERMISSION_DENIED`
3. Attempting `list` on `/vaults` or `/vaults/vault1/readers` to enumerate vaults -> `PERMISSION_DENIED`
4. Identity spoofing (`uid: "userA"` or `ownerUid: "userA"` while authenticated as `userB`) -> `PERMISSION_DENIED`
5. Shadow field injection (`{ ...validState, isAdmin: true }`) -> `PERMISSION_DENIED`
6. Oversized document ID (`vaultId` or `fileId` > 128 chars or invalid characters) -> `PERMISSION_DENIED`
7. Joining `/vaults/vault1/readers/userB` with wrong or short `joinSecret` -> `PERMISSION_DENIED`
8. Reader `userB` attempting to write or delete `/vaults/vault1/files/f1` or `meta/state` -> `PERMISSION_DENIED`
9. Empty or oversized `line` (> 4096 chars) in `updates/{updateId}` -> `PERMISSION_DENIED`
10. Client-forged `createdAt` or `joinedAt` timestamp (not equal to `request.time`) -> `PERMISSION_DENIED`
11. Mutating `ownerUid` or `vaultId` during `meta/state` update -> `PERMISSION_DENIED`
12. `parts` map containing extra undocumented keys or negative chunk counts -> `PERMISSION_DENIED`
13. Regular user attempting `create`/`write` on `/admins/{uid}` or `list` on `/profiles` -> `PERMISSION_DENIED`
14. Profile write attempting to inject `password` or `role` shadow fields -> `PERMISSION_DENIED`
15. Admin email spoofing with `email_verified == false` -> `PERMISSION_DENIED`
