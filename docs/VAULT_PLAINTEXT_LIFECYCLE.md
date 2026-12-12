# Vault Plaintext Lifecycle

Preview and export open private temporary descriptors and unlink the directory entry before decryption. Plaintext still occupies storage until descriptors close. Only after authenticated decryption completes may the renderer or publisher read it. Buffers are cleared where practical. OS caches, rendered bitmaps and managed memory have no secure erasure guarantee. External copies are outside vault control.
