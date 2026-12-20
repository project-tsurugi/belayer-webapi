* fix the CSV dump, which failed on a `TIMESTAMP` value before 1970 with a fraction of a second.
* fix the CSV dump, which wrote the file in the default charset of the JVM; it is now always UTF-8.
    * Non-ASCII characters were replaced with `?` when the server ran without a UTF-8 locale (for example, `LANG` not set).
* fix the CSV load, which failed on a UTF-8 file with a byte order mark (BOM), such as one saved by Excel as "CSV UTF-8"; the mark at the head of the file is now skipped, as the API specification describes.
