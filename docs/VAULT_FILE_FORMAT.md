# Vault File Format

Version 1 uses a UUID filename ending in .sealed. Big-endian fields are version (4 bytes), plaintext length (8), wrapping IV (12), wrapped key with tag (48), then sequential ciphertext blocks of up to 262144 bytes plus 16-byte tags. Reject unexpected version, invalid length, missing data, appended bytes or failed authentication. A .part file is unpublished ciphertext. No names or text index are stored.
