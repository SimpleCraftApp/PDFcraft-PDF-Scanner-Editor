# PDF Encryption

QPDF 12.4.3 writes revision 6 AES-256 with encrypted metadata. Supply different opening and owner secrets of 12–80 printable non-space ASCII characters or generate 24 characters with SecureRandom. Protect accepts up to 16 files with the same pair. Each output commits separately. Only an authenticated owner may change both passwords or remove protection. Permissions cover copying and printing and depend on reader cooperation. Editing is restricted.

The isolated worker checks the owner, new opening password, rejected previous owner or empty password, permissions, content digests and page shapes. Encrypted jobs bypass the platform geometry pass. The independent host check covers fixtures only. Password strings in Compose and library memory cannot be guaranteed erased.
