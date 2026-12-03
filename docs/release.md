# Change Log

## ver 1.5.5 (Since ver 1.5.4)

### Breaking changes

* split the installation into three steps: `apt-install.sh` (root; installs Java, `jq`, Python 3 and `curl` when missing), `install.sh` (the user that runs the TsurugiDB) and `systemd/register_service.sh` (root; only to run Belayer as a systemd service).
    * `install.sh` no longer needs root and registers no service. Run it as the user that runs the TsurugiDB; a user that cannot write to `$TSURUGI_HOME/bin` gets an error. `systemd/add_service.sh` is removed.
    * the install directory defaults to the directory that holds the TsurugiDB (`/usr/lib` for `/usr/lib/tsurugi`, as before), and the storage root to `<install dir>/storage`, which `install.sh` creates and writes to `config/tsurugi-belayer.conf`. As the install directory is one per version, the default storage root does not carry over to a newer version: keep it outside the install directory with `--storage` and give the newer version the same one. Coming from an earlier version (storage root `/opt/belayer/storage`, owned by root, by default), give that directory to the user that runs the TsurugiDB and pass it with `--storage`.
    * the unit of Belayer runs as the owner of the install directory (`User=` / `Group=`; root before). `register_service.sh` stops when the TsurugiDB belongs to another user.
    * a re-install of the same version keeps the files already in `config/`.
* the offline backup now shuts down the TsurugiDB when the backup command ends, whether it succeeds, fails or is canceled. It used to leave the TsurugiDB running in quiesce mode after the backup. Start the TsurugiDB again (for example with `/api/db/start`) to use it after an offline backup.

### Feature improvements

* add `systemd/register_service.sh`, which registers Belayer and the TsurugiDB as systemd services. The TsurugiDB runs in a unit of its own (`tsurugidb-<name>.service`), and Belayer starts it with `sudo systemctl start` of that unit; a sudoers entry lets the user run that command, and nothing else, without a password. `--with-auth-server` also registers the authentication server (harinoki), `--tsurugidb-only` the TsurugiDB alone. `systemd/unregister_service.sh` removes them.
* add `--tsurugi-home`, `--tsurugi-conf`, `--storage`, `--port` and `--management-port` to `install.sh`. It writes `TSURUGI_URL` from `[ipc_endpoint] database_name` of the configuration of the TsurugiDB. For several TsurugiDBs on one node, install one Belayer for each as its user, with other ports and another service name (`--name`).
* set `TSURUGI_TGCTL_COMMAND` to `bin/tgctl_dispatch.sh`, which decides how the TsurugiDB is started and passes everything else on to `tgctl_w` (`BELAYER_TGCTL_DELEGATE`). Without systemd, it starts the TsurugiDB in a session and process group of its own.
* start the TsurugiDB in quiesce mode for an offline backup through the systemd unit of the TsurugiDB (`tsurugidb-<name>.service`, registered by `register_service.sh`), as the TsurugiDB started normally, so that it no longer runs in the service of Belayer. Without systemd, it is started in a session and process group of its own.

### Bug fixes

* fix the TsurugiDB started through Belayer, which stopped together with the systemd service of Belayer (stop, restart or crash). Registered with `register_service.sh`, the TsurugiDB runs in a service of its own.
* fix `--prefix` of `install.sh`, which took any argument as the install directory.
* fix the monitoring of the jobs, which stopped for every job until a restart when a monitoring file had a line that was not a JSON status (or was read before its writer finished it). Such a line is now logged as a warning and skipped, and a line is read only after its newline is written.
* fix the update of the role-user mapping, which accepted a user ID pattern that is not a valid regular expression. Such a mapping made the authentication fail for every user, even after a restart, and could not be undone with the API. The update now rejects it with 400.
* fix the update of the role-user mapping, which returned 500 when the mapping could not be saved to the file but applied the new mapping anyway until a restart. The mapping is now applied only after it is saved.
* stop the server at startup with a message when the saved role-user mapping file is invalid, instead of starting with a mapping that fails every authentication. A failure to save the default mapping at startup is now a warning instead of a startup failure.
* fix the DB status API, which failed when `tgctl` wrote a warning to the standard error (e.g. about a section of `tsurugi.ini` that the TsurugiDB does not know). The starts of a backup and a restore, which check the DB status, failed too. The standard error of the status command is now logged as a warning instead of being parsed with the status, and the status script prints nothing but the status to the standard output.
* fix the cancel of an offline backup and a restore, which stopped only the wrapper command (`tgctl_w`) and left `tgctl` running. A canceled restore could go on writing the data of the TsurugiDB. The cancel now stops the command with all of its descendants (SIGTERM, then SIGKILL after 10 seconds) and marks the job CANCELED after they have ended, so the cancel API may take up to about 15 seconds to respond. The same applies to the jobs canceled when the server stops.
    * A canceled restore leaves the data of the TsurugiDB partly restored. Do not start the TsurugiDB on it; run the restore again.
* fix the cancel of an offline backup, which went on to zip the partial backup into the directory of the user as `backup-<jobId>.zip`, a name that does not tell it from a complete backup, and showed its path as the `zipFilePath` of the canceled job. The partial files are now discarded, and a zip made while the job was being canceled is removed.
* fix the cleanup of a failed or canceled online backup, which left the zip file made so far in the directory of the user (the cleanup of a failed backup looked for it at a wrong path, and a cancel did not clean up at all) and kept the file open. The zip file is now closed and removed.

### Misc changes

* update tsubakuro dependencies to version 1.17.0.

### Full Changelog

https://github.com/project-tsurugi/belayer-webapi/compare/1.5.4...1.5.5

## ver 1.5.4 (Since ver 1.5.3)

### Breaking changes

* the external commands get the authentication token in the environment variable `TSURUGI_AUTH_TOKEN`, no longer with `--auth-token`. A command set in `TSURUGI_TGCTL_COMMAND` or `TSURUGI_TGHA_COMMAND` has to take the token from that variable (`tgctl` does). Install the `tgctl_w` and `tgha_w` of this version together with the server: the server no longer quotes the arguments it passes, which the older `tgctl_w` expected.
    * the command templates (`webapi.cli.cmd.*`) no longer quote their placeholders and no longer have `--auth-token`. Overridden templates have to follow.

### Bug fixes

* add `BELAYER_FORWARD_HEADERS_STRATEGY` to run behind a reverse proxy that sends its own address as `Host` (e.g. nginx with its default `proxy_set_header Host $proxy_host`). Set it to `framework` and have the proxy add `X-Forwarded-Host` and `X-Forwarded-Proto`, and the server takes the URL the client requested from these headers.
    * without it, requests from WebAdmin with an `Origin` header (e.g. login) were rejected as cross-origin (403), and the Endpoints API (`/api/instance/list`) returned the proxy's address when `endpoints.csv` lists no endpoint.
    * the default `none` ignores these headers, as before. Keep it when clients can reach the server directly.
* stop writing the authentication token to the DEBUG log. Jobs and request parameters (e.g. of the dump, load, backup, restore and session APIs) were logged with `toString()`, which included the token, and so was the login result with the issued access and refresh tokens.
    * Note: `com.tsurugidb` logs at DEBUG unless `BELAYER_LOG_LEVEL` is set.
* run the external commands (`tgctl_w`, `tgha_w` and the DB status script) with one argument per value. `tgctl_w` joined its arguments into one command line and ran it with the shell, so the shell interpreted the values given to the session APIs (e.g. a session variable value).
    * pass the authentication token in the environment variable `TSURUGI_AUTH_TOKEN` instead of on the command line, where other users of the host could read it.
* check the values of the session APIs and the DB sync API, and return 400 for a session ID that is not a number, a variable name other than 1 to 100 letters, digits, `_` and `.`, a variable value other than 1 to 100 printable ASCII characters, and a `from` other than an endpoint (letters, digits, `.` `_` `-` `:` `/` `[` `]`).
* fix `install.sh`, which went on installing when java was not found or its version could not be read. It now also exits with 1 when it stops on an error (`exit -1` gave 2 under `sh`).
* verify the access token of each request with the authentication server (harinoki). The token was only decoded, without checking its signature or its expiration, so a token that harinoki did not issue, or one that had expired, was accepted.
    * a verified token is reused until the earlier of its expiration and `TSURUGI_AUTH_VERIFY_CACHE_MAX_MIN` (default `30` minutes, `0` verifies on every request).
    * while harinoki is not available, a token not verified before is rejected with 401.
    * the wait for harinoki to answer the verification is limited by `TSURUGI_AUTH_VERIFY_TIMEOUT_MS` (default `1000` milliseconds, `0` waits without limit). When harinoki does not answer in time, the request is rejected with 401.
    * with the `authmock` profile, which has no authentication server, only the kind (access token) and the expiration are checked.

### Misc changes

* fix a typo in the path of the TLS setting document.

### Full Changelog

https://github.com/project-tsurugi/belayer-webapi/compare/1.5.3...1.5.4

## ver 1.5.3 (Since ver 1.5.2)

### Breaking changes

* rename the property for the minimum Java major version checked at startup, from `webapi.required.java_majar_version` to `webapi.required.java_major_version`(maj**a**r -> maj**o**r), and add the environment variable `BELAYER_REQUIRED_JAVA_MAJOR_VERSION` to override it.
    * **A setting given under the old name (e.g. `WEBAPI_REQUIRED_JAVA_MAJAR_VERSION`) is no longer read, and the default `11` applies without any warning.** Use `BELAYER_REQUIRED_JAVA_MAJOR_VERSION` instead.
* `POST /api/transaction/status/{transaction_id}` now returns 400 (`Invalid parameter. Specify commit/rollback.`). It reached the Finish Transaction API (`POST /api/transaction/{type}/{transaction_id}`), which accepted `status` as `{type}` and returned the transaction status without finishing it. Use the Show Transaction Status API (`GET /api/transaction/status/{transaction_id}`), which is not changed.
    * WebAdmin and RemoteCLI do not call these APIs.
* the management port (`BELAYER_MANAGEMENT_PORT`, default 18000) now serves only `health` and `prometheus` by default. It served the actuator endpoints `health`, `info`, `beans`, `env` and `prometheus`, the OpenAPI document and Swagger UI, all without authentication.
    * `BELAYER_MANAGEMENT_EXPOSURE` (comma-separated, default `health,prometheus`) lists what it serves. Add `info`, `env`, `beans`, `openapi` or `swagger-ui` for a while when needed; they are not for production use. With `openapi` or `swagger-ui`, the URLs are `/management/openapi/springdocDefault` and `/management/swagger-ui`.
    * the port stays open by default, for the metrics. `BELAYER_MANAGEMENT_ENABLED=false` closes it.

### Bug fixes

* **[Security]** fix the Restore API (`POST /api/restore`, `zipFilePath`) and the Load API (`POST /api/load/{table}`, `files`) to reject a path that points outside the user's storage directory with 400. A path with `../` could restore from any zip file the server can read, load (and then dump) another user's files, and tell whether a file exists. The check is now shared by all file paths given to the APIs.
* stop writing the authentication token in plain text to files and logs.
    * `show_db_status.sh` wrote its arguments, including the token, to `/tmp/show_db_status_out.log` on every call. It now writes the log only when Belayer logs at DEBUG, with the token masked, and creates the file with mode 600.
    * the stubs `tgctl_w` and `tgha_w` wrote every command line, including `--auth-token`, to `/tmp/tgctl_w_history.log` and `/tmp/tgha_w_history.log`. They now write the history only when Belayer logs at DEBUG, with the token masked, and create the files with mode 600.
    * the command lines of the external commands written to the DEBUG log of Belayer now have the token masked.
    * Note: `com.tsurugidb` logs at DEBUG unless `BELAYER_LOG_LEVEL` is set.
* fix the rollback of a stateful transaction (`POST /api/transaction/rollback/{transaction_id}`), which always returned 400 and left the transaction open until it timed out.
* return 400 instead of 500 for missing items in the requests of the file APIs.
    * delete file / delete directory without `path`, delete files without `pathList` or with `null` in it (nothing is deleted then), download zip without a body, without `pathList` or with `null` in it.
    * `destDir` of the Upload API is now optional; without it, the files are saved directly under the user's storage directory (as with `""`).
* fix the Download Zip API (`POST /api/downloadzip`) failing with 500 for files directly under the user's storage directory (e.g. `a.parquet`), as WebAdmin sends them when such files are selected. Paths such as `./x/a` and `x/b` are now also taken as the same directory.
* return 400 instead of 200 with no body, doing nothing, when the request body is empty, for the Session Variable Setting API, the Session Kill API and the Role-User Mapping Update API.
* fix the job list file (`belayer_jobs.json`) handling.
    * it was rewritten on every read of a job, in place, so a crash while writing it lost the job history at the next start. It is now written in the background when jobs change (and every 5 seconds for progress), and replaced atomically. The format is unchanged.
    * fix a deadlock between canceling a job and a job finishing at the same time.
    * a failure to write the file is now logged as a warning and no longer fails the API call.
* release resources that were left behind.
    * restore and offline backup did not stop watching their monitoring file, which kept a file watch and the job in memory, and could overwrite the progress of a finished job.
    * the DB Status API (also called when a backup or a restore starts) left a file `monitoring-*.log` under `${java.io.tmpdir}/belayer-db-status` on every call.
    * close file streams that were left open until garbage collection.
* fix `start_server.sh` so that the settings in `tsurugi-belayer.conf` take effect.
    * export `CONF_FOLDER`. Without it, the launch script in the JAR could not locate `tsurugi-belayer.conf`.
    * read `tsurugi-belayer.conf` and export all its variables before launching the JAR, as systemd does with `EnvironmentFile`. The launch script in the JAR sources the conf without exporting it, so only `JAVA_OPTS` and `RUN_ARGS` took effect, and settings such as `BELAYER_LOG_LEVEL` were ignored.
    * check `TSURUGI_HOME` after reading the conf, so that it no longer has to be set in the calling shell. The value in the conf takes precedence over the calling shell.
    * `start_server.sh` is a fallback script to launch manually. The systemd service does not use it and is not affected.
* `install.sh` now puts `${TSURUGI_HOME}/bin/mode.txt` (containing `standalone`) next to the stubs `tgctl_w` and `tgha_w`. Without it, until a DB start through Belayer wrote it, the DB Status API returned the mode `stop`, e.g. right after TsurugiDB was started in another way. An existing file is kept.
* fix the Backup/Restore Cancel API (`/api/br/cancel`) to accept `P_BACKUP` as well as `P_RESTORE`, as `docs/belayer_authorization.md` states. A user holding only `ROLE_BACKUP` could start a backup job but could not cancel it (403).
* narrow the path match of the Finish Transaction API from `/api/transaction/**` to `/api/transaction/{type}/{transaction_id}`, so that it does not take over the permission settings of the other APIs under `/api/transaction/`. <u>This does not change the current behavior</u>, since all of them require `P_STREAM_API`.

### Misc changes

* build with JDK 17 (Gradle toolchain) while keeping Java 11 as the target and the runtime requirement. CI also uses JDK 17.
* update README.md.
    * state that building requires Java 17 and running requires Java 11 or later.
    * list `TSURUGI_TGCTL_COMMAND` and `TSURUGI_TGHA_COMMAND` in the environment variable table.
    * correct the default value of `BELAYER_DEFAULT_ROLE_USER_MAPPING` to `{"ROLE_ADMIN": [".*"]}`, and note that it grants `ROLE_ADMIN` to every authenticated user unless set explicitly.
    * correct the JAR name to `tsurugi-belayer.jar`.
* fix the key name in the Instance List API example in the WebAPI document (`endpoinsts` -> `endpoints`).
* fix the section links in the getting started document.
* describe every route in the OpenAPI document (operation, parameters, request body, responses and the required permission), and give it the version of Belayer instead of `unspecified`. The items of the request bodies that the server sets by itself (e.g. `uid`) are no longer shown as inputs.
* document the requirements and limits.
    * README: Python 3.10 or later is required by the stubs `tgctl_w` and `tgha_w` (they use the `match` statement).
    * the WebAPI document: the DB Start API and the DB Change Mode API accept only `standalone` as the mode.
* update `docs/belayer_authorization.md` to the permissions in the code: `P_STREAM_API` (not `P_STREAM`), `P_LIST_ENDPOINTS`, `P_DB_CHANGE_MODE` and `P_DB_SYNC`, the role x permission table and the `/api/list/roles` example.
* write the Javadoc of the public API so that the javadoc of JDK 17 reports no warnings or errors, and remove `javadoc.failOnError = false`, so that a Javadoc error now stops the build.
* clean up the code: remove unused classes and arguments, make constants final, fix names.
* the tests pin the Spring profile `test-group`, so that `SPRING_PROFILES_ACTIVE` in the environment no longer breaks them.
* the release workflow publishes a tag ending with `-snapshot` or containing `-beta` (in any case) as a prerelease, not as the latest release.
* add a VS Code dev container (`.devcontainer`) on the official TsurugiDB image.

### Full Changelog

https://github.com/project-tsurugi/belayer-webapi/compare/1.5.2...1.5.3

## ver 1.5.2 (Since ver 1.5.1)

### Misc changes

* update tsubakuro dependencies to version 1.16.0.

## ver 1.5.1 (Since ver 1.5.0)

### Misc changes

* add the return value into the error messages when show_db_status.sh failed.

### Bug fixes

* fix Belayerinitilizer and BelayerShellScriptInitializer in spcified profiles such as authmock, test-group.
* fix stub to use TSURUGI_HOME env variable.

### Full Changelog

https://github.com/project-tsurugi/belayer-webapi/compare/1.5.0...1.5.1

## ver 1.5.0 (Since ver 1.4.8)

Since [ver 1.4.7](https://github.com/project-tsurugi/belayer-webapi/releases/tag/1.4.7)

### Breaking changes

* Some new APIs and extended APIs for multi-node feature. 
    * [New] Endpoint List API（エンドポイント一覧取得API）
    * [New] Db ChangeMode API（DB起動モード変更API）
    * [New] Db Sysnc API（DB同期API）
    * [Changed] DbStatusAPI（DBステータス確認API）: add field item into output.  
* **belayer-webapi now requires `jq` and `python3` command.**
* change default setting for CORS, from all allowed to all deny as default.
* enable to control access log by environment variables.
* enable to output logs when authentication/authorization failed.
* introduce BELAYER_HOME and directory to place config files which includes `endpoint.csv` and `instance_info.json`.
* change JAR name from tsurugi-webapp-xxx.jar to tsurugi-belayer.jar
* organize spring application.properites and profiles.
* introduce springbooot launch script which is automatically included in JAR and the systemd service setting follows it.
* add stub scirpts for tgctl, tgha which provides dummy multi-nodes feature. **These script requires `pyton3`.**
* add initilalizer funciton to check Java version and to check requied commands.
* add initializer function to place shell scripts into `proc` directory.

### Misc changes

* update dependencies.
* update artifacts for CI/CD. 

### Full Changelog

https://github.com/project-tsurugi/belayer-webapi/compare/1.4.7...1.5.0
