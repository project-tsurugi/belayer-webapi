
# Belayer

1. Web API
1. Belayer Server Docker Image
1. Create Distributions
1. Installing Distributions


## 1. WebApi

### Requirement

* Java 17 to build
    * The compiler targets Java 11 (`options.release = 11` in `webapi/build.gradle`),
      so Java 11 or later is enough to run the server.
* jq
* Python 3.10 or later, as `/usr/bin/python3`
    * The `tgctl_w` / `tgha_w` scripts in `distribution/stub/` use the `match` statement, which Python 3.10 introduced.

### How to build

And build with gradle.

```console
$ cd webapi
$ ./gradlew clean build -x test
```

### How to execute

```console
$ cd webapi
$ java -jar build/libs/tsurugi-belayer.jar
```

Ctrl-C to shutdown.

### How to access

* API

    ```console
    $ curl http://localhost:8000/api/hello
    ```

* Health Check (on the management port, which is open unless `BELAYER_MANAGEMENT_ENABLED=false`)

    ```console
    $ curl http://localhost:18000/management/health
    ```

### Application Settings

You can configure the Belayer Server with environment variables.
See the env var table below.

|Environment Variable|Description|Default Value<br/>(used when variable is not defined)|
|:----|:----|:----|
|BELAYER_SERVER_PORT|server port for this web application.|`8000`|
|BELAYER_MANAGEMENT_PORT|management port for this web application. Not used when `BELAYER_MANAGEMENT_ENABLED` is `false`.|`18000`|
|BELAYER_MANAGEMENT_ENABLED|Set `false` to close the management port. It answers **without authentication**; what it serves is set by `BELAYER_MANAGEMENT_EXPOSURE`.|`true`|
|BELAYER_MANAGEMENT_EXPOSURE|Comma-separated endpoints served on the management port. The default serves health checks and metrics only. Add `info`, `env`, `beans`, `openapi` (the OpenAPI document) or `swagger-ui` for a while to investigate a problem; they show settings and internals and are not for production use.|`health,prometheus`|
|BELAYER_HOME|Installed directory.|`/usr/lib/tsurugi-belayer`|
|BELAYER_LOG_LEVEL|Log level for belaer WebAPI Server.|`WARN`|
|BELAYER_AUTH_ERROR_LOG_LEVEL|Log level for authentication/authorization error. Set WARN if you want to output logs when A&A error caused.|`ERROR`|
|BELAYER_ACCESS_LOG_ENABLED|Set `true` to out Jetty Access Log.|`false`|
|BELAYER_CONFIG_ROOT|The directory path to place Belayer config files.|`${BELAYER_HOME}/config`|
|BELAYER_ALLOWED_ORIGINS|The CORS setting for allowed origins. comma sparated strings.|``(means not permit CORS)|
|BELAYER_ALLOWED_METHODS|The CORS setting for allowed methods. comma sparated strings.|``(means not specify Methods)|
|BELAYER_ALLOWED_HEADERS|The CORS setting for allowed headers. comma sparated strings.|``(means not specify Headers)|
|BELAYER_ALLOW_CREDENTIALS|The CORS setting for allow credentials. (true or false) |`false`|
|BELAYER_FORWARD_HEADERS_STRATEGY|Set `framework` when the server is behind a reverse proxy, to take the URL the client requested from the `X-Forwarded-Host` / `X-Forwarded-Proto` / `X-Forwarded-Port` (or `Forwarded`) headers the proxy adds. *4|`none`(ignore these headers)|
|BELAYER_STORAGE_ROOT|The directory path to use as Belayer storage.|`/opt/belayer/storage`|
|TSURUGI_URL|URL to connect Tsurugi database.|`ipc:tsurugi`|
|TSURUGI_CONNECT_TIMEOUT_SEC|connect timeout seconds for Tsurugi database.|`5`|
|TSURUGI_SESSION_TIMEOUT_MIN|session timeout minutes for Tsurugi database.|`15`|
|TSURUGI_HOME|Tsurugi HOME directory.|`/usr/lib/tsurugi`|
|BELAYER_REQUIRED_JAVA_MAJOR_VERSION|Minimum Java major version the server checks for at startup.|`11`|
|TSURUGI_CONF|Tsurugi configuration file path.|`${TSURUGI_HOME}/var/etc/tsurugi.ini`|
|TSURUGI_TGCTL_COMMAND|Command used to start, stop and inspect Tsurugi database. *3|`${TSURUGI_HOME}/bin/tgctl_w`|
|TSURUGI_TGHA_COMMAND|Command used for the HA operations (mode switch, database apply). *3|`${TSURUGI_HOME}/bin/tgha_w`|
|TSURUGI_AUTH_URL|URL for authentication server "harinoki".|`http://localhost:8080/harinoki`|
|TSURUGI_AUTH_AT_EXPIRATION_MIN|The expiration minutes for Access Token.|`10`|
|TSURUGI_AUTH_VERIFY_CACHE_MAX_MIN|Maximum minutes to reuse the result of verifying an Access Token with "harinoki" (never beyond the token's expiration). `0` verifies on every request.|`30`|
|TSURUGI_AUTH_VERIFY_TIMEOUT_MS|Maximum milliseconds to wait for "harinoki" to answer the verification of an Access Token. When it does not answer in time, the request is rejected with 401. `0` waits without limit.|`1000`|
|BELAYER_DEFAULT_ROLE_USER_MAPPING|Initial role-user mapping(JSON String) *1 *2|`{"ROLE_ADMIN": [".*"]}`|
|BELAYER_MAX_FILE_LIST_SIZE|Max size to list the files.|`500`|
|BELAYER_JOB_EXPIRATION_DAYS|Epiration days for the job history data.|`3`|
|BELAYER_DL_ZIP_COMPRESS_LEVEL|Zip compress level to download the all file contents in the specified directory.<br/>(0-9 or -1 as default)|`-1`(default compress level)|
|BELAYER_BK_ZIP_COMPRESS_LEVEL|Zip compress level to archive back up files.<br/>(0-9 or -1 as default)|`-1`(default compress level)|
|BELAYER_ADMIN_PAGE_ENABLED|Serve WebAdmin Contents.(optional, not supported as default)|`false`|
|BELAYER_ADMIN_PAGE_PATH|WebAdmin page path.|`/admin`|
|BELAYER_WEBADMIN_LOCATION|Path to WebAdmin Contents.(optional, not supported as default)|`file://dev/null`|

* *1: See [Belayer Authorizaion](./docs/belayer_authorization.md#ロールを持つユーザの指定例) document.
* *2: The user IDs are specified as regular expressions. The default value `{"ROLE_ADMIN": [".*"]}` therefore grants `ROLE_ADMIN` to **every authenticated user**. Be sure to set this variable explicitly for production use.
* *3: `tgctl_w` and `tgha_w` are the wrapper/stub scripts shipped in `distribution/stub/` and installed into `$TSURUGI_HOME/bin/` by `install.sh`. Point these variables at the official commands once they are available.
    * The server runs these commands with one argument per value and passes the authentication token in the environment variable `TSURUGI_AUTH_TOKEN` rather than with `--auth-token`. A command used here has to take the token from that variable, as `tgctl` does.
    * This value is used only when the role-user mapping file (`${BELAYER_STORAGE_ROOT}/belayer_role_users.json`) does not exist. Once the mapping has been updated via the `/api/update/roleuser` API, the file takes precedence and changing this variable has no effect. If the file is invalid (e.g. a user ID pattern is not a valid regular expression), the server does not start; fix the file and start it again.
* *4: Behind a reverse proxy that sends its own address as `Host` (e.g. nginx with its default `proxy_set_header Host $proxy_host`), the server otherwise sees that address: requests from WebAdmin are rejected as cross-origin (403), and the Endpoints API (`/api/instance/list`) returns that address when `endpoints.csv` lists no endpoint. Configure the proxy to add the headers, for example with nginx:
    ```
    proxy_set_header X-Forwarded-Host  $http_host;
    proxy_set_header X-Forwarded-Proto $scheme;
    ```
    (`$http_host` is the `Host` the client sent, with the port if any.)
    Keep `none` when clients can reach the server directly, since they could then send these headers themselves. Without this setting, listing the public URL in `endpoints.csv` works around the Endpoints API part only.

### How to use mock Authentication for development

* Launch Java process with the profile option.
    * `java -Dspring.profiles.active=authmock -jar path/to/belayer.jar`
* You can use dummy users defined as uid=password in `webapi/src/main/resources/application-authmock.properties`


## 2. Belayer Server Docker Image


### How to build Belayer Server Docker Image

1. pull Tsurugi Docker image

```console
$ sudo docker pull ghcr.io/project-tsurugi/tsurugidb:latest
```

2. Start Server and Step in Docker Container.

```console
$ docker-compose up -d
$ docker-compose exec server bash
```

## 3. Create Distributions

### Requirement

See requirements to build each components.

* [WebAPI: Requirement](#requirement)

### How to create Belayer Distributions.

```console
$ cd distribution
$ sh create_archives.sh
```

The distribution files will be in the following directory.

* ```distribution/dist```

```console
$ ls dist
tsurugi-webapp-x.x.x.tar.gz
```

* tsurugi-webapp-x.x.x.tar.gz
    * WebAPI Server(without WebAdmin Page), installation scripts, etc.

## 4. Installing Distributions

### WebAPI

#### Install to the default directory.

```console
$ tar -zxvf tsurugi-webapp-x.x.x.tar.gz
$ cd tsurugi-webapp-x.x.x
$ sudo sh install.sh
```

Belayer Web API Server is installed under `/usr/lib`.

```console
$ ls /usr/lib/tsurugi-webapp-*
tsurugi-webapp-x-x-x
```
Execute `/usr/lib/tsurugi-webapp-x-x-x/bin/start_server.sh` to start belayer server.
It reads `config/tsurugi-belayer.conf` and passes all the variables in it to the server, including `TSURUGI_HOME`, which `install.sh` writes there.
The values in the conf take precedence over the environment variables of the calling shell.

#### Install to another directory.

You can specify install directory using `--prefix` option.

```console
$ tar -zxvf tsurugi-webapp-x.x.x.tar.gz
$ cd tsurugi-webapp-x.x.x
$ sh install.sh --prefix=$HOME/tsurugi-webapp
$ ls $HOME/tsurugi-webapp/*
tsurugi-webapp-x-x-x
```

Execute `<your_prefix>/bin/start_server.sh` to start belayer server, which reads `config/tsurugi-belayer.conf` in the same way.

#### Execute belayer server as Systemd service

Copy service definition file to `/etc/systemd/system`.

```sh
sudo cp tsurugi-webapp.service /etc/systemd/system
sudo systemctl enable tsurugi-webapp.service
```

**Note: If you have changed the directory to be installed belayer, you have to apply your setting to the `TSURUGI_HOME` path and the `ExecStart` path in `tsurugi-webapp.service`.**

tsurugi-webapp.service

```text
[Service]
Type=simple
Environment=TSURUGI_HOME=/usr/lib/tsurugi
ExecStart=/usr/lib/tsurugi-webapp-#VERSION#/bin/start_server.sh
Restart=no
```