# PDF digital signatures

The read-only inspector opens AcroForm signature fields and document permissions. It shows the declared subfilter and whether a four-element ByteRange is incomplete, out of bounds, reaches the file end, or leaves trailing bytes. The range report describes the structure supplied by the PDF. It provides no cryptographic verdict about the document, certificate or later revision.

The isolated worker rejects mutations when signature fields, signature flags or document permissions are present. Certificate import, Android signing keys, chain trust, timestamping, revocation and cryptographic PDF signing remain unavailable in the app.
