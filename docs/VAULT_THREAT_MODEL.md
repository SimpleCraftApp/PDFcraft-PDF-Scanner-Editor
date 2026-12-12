# Vault Threat Model

Authenticated encryption protects copied vault files without the device key. File counts, sizes, timestamps and opaque IDs remain visible. There is no rollback protection against restoration of an older valid file. Root access, malicious keyboards, a compromised OS, unlocked sessions, external exports and physical cameras remain outside the protection boundary. Device authentication and process-death behaviour remain release gates.
