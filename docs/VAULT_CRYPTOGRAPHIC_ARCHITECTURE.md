# Vault Cryptographic Architecture

Each import generates a random 256-bit document key. AES-GCM wraps it with a Keystore key, binding the random document identifier as associated data. Each 256 KiB chunk uses AES-GCM with a 128-bit tag. Its 96-bit nonce is eight zero bytes followed by the chunk index. File length and index are authenticated. Never reuse a document key for an update. Verify decrypted SHA-256 against the source before rename.
