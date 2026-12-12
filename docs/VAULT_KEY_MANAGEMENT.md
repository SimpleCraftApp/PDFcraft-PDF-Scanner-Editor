# Vault Key Management

The AndroidKeyStore alias pdfcraft.vault.v1 requires user authentication with a 30-second validity interval. UI access expires after 25 seconds or on stop. Existing sealed files block silent key recreation if the alias disappears. No escrow, recovery password or cloud backup exists. Credential removal, key invalidation, data clearing or uninstall may cause permanent loss. Hardware backing is device-dependent.
