* fix the CSV dump, which failed on a `TIMESTAMP` value before 1970 with a fraction of a second.
* fix the CSV dump, which wrote the file in the default charset of the JVM; it is now always UTF-8.
    * Non-ASCII characters were replaced with `?` when the server ran without a UTF-8 locale (for example, `LANG` not set).
