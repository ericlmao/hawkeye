#!/usr/bin/env bash
# Runs a command with every database server of the integration tests, and stops them again:
#   scripts/tests/engines.sh ./gradlew test
# MySQL, MariaDB, PostgreSQL and ClickHouse run unpacked as this user, without Docker or root, on free ports of
# 127.0.0.1, with a password and a data folder made for this run. The archives are pinned by SHA-256 and kept in
# HAWKEYE_ENGINES (~/.cache/hawkeye-engines, about 420 MB of downloads, 1.6 GB unpacked). Linux x86-64 with bash, curl, tar, unzip and
# dpkg-deb. HAWKEYE_TEST_ALL=1 makes the build fail when a test is skipped all the same.
set -euo pipefail
[ $# -gt 0 ] || { echo "usage: $0 <command...>" >&2; exit 2; }
[ "$(uname -sm)" = "Linux x86_64" ] || { echo "$0: only for Linux on x86-64" >&2; exit 2; }

STORE=${HAWKEYE_ENGINES:-$HOME/.cache/hawkeye-engines}
CENTRAL=https://repo1.maven.org/maven2
DEBIAN=https://deb.debian.org/debian/pool/main
mkdir -p "$STORE"

# fetch <folder> <sha256> <url>: unpacks an archive once; the folder carries its version.
fetch() {
  local folder=$STORE/$1 sum=$2 url=$3 part
  [ -d "$folder" ] && return
  part=$(mktemp -d "$STORE/part.XXXXXX")
  echo "engines: fetching ${url##*/}" >&2
  curl -fsSL --retry 3 -o "$part/archive" "$url"
  echo "$sum  $part/archive" | sha256sum -c --quiet
  mkdir "$part/files"
  case $url in
    *.deb) dpkg-deb -x "$part/archive" "$part/files" ;;
    *.jar) unzip -q "$part/archive" -d "$part/files" ;;
    *.tgz) tar -xzf "$part/archive" -C "$part/files" --strip-components=1 ;;
    *.tar.xz) tar -x -I "$XZ" -f "$part/archive" -C "$part/files" --strip-components=1 ;;
  esac
  if [ -f "$part/files/postgres-linux-x86_64.txz" ]; then
    tar -x -I "$XZ" -f "$part/files/postgres-linux-x86_64.txz" -C "$part/files"
  fi
  mv "$part/files" "$folder"
  rm -rf "$part"
}

# One build at a time fills the store.
exec 9> "$STORE/lock"
flock 9
rm -rf "$STORE"/part.*  # of a build that was stopped
fetch xz-5.4.1 cc6dc501e0c06be3f89e9a7f8dfd7a97f92aadfd9daa60fad19b90d6a5558b80 "$DEBIAN/x/xz-utils/xz-utils_5.4.1-1+deb12u1_amd64.deb"
XZ=$STORE/xz-5.4.1/usr/bin/xz
fetch libaio-0.3.113 d1476e4beab3d85f8a7d31de94c27472711ed3ef399ce70708e24b259426125b \
  "$DEBIAN/liba/libaio/libaio1_0.3.113-4_amd64.deb"
fetch libnuma-2.0.16 639e1ab6bd66ead40db8a22c332d7199679fa22db261cac34444eb8eb4c17dda \
  "$DEBIAN/n/numactl/libnuma1_2.0.16-1_amd64.deb"
fetch mysql-8.4.7 543ec7d310c4f0786344d243663e5db9e985b03e741ee935370ab08b3274f05a \
  https://cdn.mysql.com/archives/mysql-8.4/mysql-8.4.7-linux-glibc2.28-x86_64-minimal.tar.xz
fetch mariadb-11.4.5 5c6dcab86a79b6cd6b8957ce48a66a97312150ee86fab8ae658495ab09841854 \
  "$CENTRAL/ch/vorburger/mariaDB4j/mariaDB4j-db-linux64/11.4.5/mariaDB4j-db-linux64-11.4.5.jar"
fetch postgresql-16.16 585c1697098e5fbc8716b26901cdb3a829e6f3be5b5efa13dfe87b7e5cc55f5b \
  "$CENTRAL/io/zonky/test/postgres/embedded-postgres-binaries-linux-amd64/16.16.0/embedded-postgres-binaries-linux-amd64-16.16.0.jar"
fetch clickhouse-25.8.33.6 130c1492d20d69a944ccf3be3111fc6b27155923188d4475deff432124599761 \
  https://packages.clickhouse.com/tgz/stable/clickhouse-common-static-25.8.33.6-amd64.tgz

# The drivers the plugin downloads for an import. The test JVMs look up no host names, so they are put where the tests
# keep them; names and sums are those of core.repository.coreprotect.driver.DriverArtifact.
driver() {
  local file=$HOME/.cache/hawkeye-ref/drivers/${2##*/}
  [ -f "$file" ] && return
  mkdir -p "${file%/*}"
  echo "engines: fetching ${2##*/}" >&2
  curl -fsSL --retry 3 -o "$file.part" "$CENTRAL/$2"
  echo "$1  $file.part" | sha256sum -c --quiet
  mv "$file.part" "$file"
}
driver 5f11500c4fe8af47cfb15b36bb92e22597ad2109556c1564823e2db1a210072e \
  org/duckdb/duckdb_jdbc/1.4.5.0/duckdb_jdbc-1.4.5.0.jar
driver d83736e24306e11929b0cf81b3306ae903c6f51c735c509ad5680c88640d99ce \
  com/clickhouse/clickhouse-jdbc/0.10.0/clickhouse-jdbc-0.10.0-all.jar
flock -u 9
exec 9>&-

MYSQL=$STORE/mysql-8.4.7
MARIADB=$STORE/mariadb-11.4.5/ch/vorburger/mariadb4j/mariadb-11.4.5/linux
POSTGRES=$STORE/postgresql-16.16
CLICKHOUSE=$STORE/clickhouse-25.8.33.6/usr/bin/clickhouse
SYSTEM_LIBS=$STORE/libaio-0.3.113/usr/lib/x86_64-linux-gnu:$STORE/libnuma-2.0.16/usr/lib/x86_64-linux-gnu
chmod -f +x "$MARIADB"/bin/* "$MARIADB"/scripts/* 2>/dev/null || true

# A short path: a socket's may have 107 characters.
RUN=$(mktemp -d "${TMPDIR:-/tmp}/hk-engines.XXXXXX")
chmod 700 "$RUN"
PASSWORD=$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
PIDS=()

stop() {
  local status=$?
  trap - EXIT
  if [ "${#PIDS[@]}" -gt 0 ]; then
    # The data goes with them, so none has to save it: SIGQUIT is PostgreSQL's fast way out that leaves nothing behind.
    [ -z "${POSTGRES_PID:-}" ] || kill -QUIT "$POSTGRES_PID" 2>/dev/null || true
    for pid in "${PIDS[@]}"; do
      [ "$pid" = "${POSTGRES_PID:-}" ] || kill -9 "$pid" 2>/dev/null || true
    done
    wait "${PIDS[@]}" 2>/dev/null || true
  fi
  rm -rf "$RUN"
  exit "$status"
}
trap stop EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP

# start <name> <command...>: a server in the background, its output in a log.
start() {
  local name=$1
  shift
  "$@" > "$RUN/$name.log" 2>&1 < /dev/null &
  PIDS+=($!)
}

# ready <name> <pid> <command...>: waits until the command succeeds.
ready() {
  local name=$1 pid=$2 i
  shift 2
  for i in $(seq 240); do
    if "$@" > "$RUN/$name.ready" 2>&1; then
      return
    fi
    kill -0 "$pid" 2>/dev/null || break
    sleep 0.25
  done
  echo "engines: $name did not start:" >&2
  tail -20 "$RUN/$name.log" "$RUN/$name.ready" >&2
  exit 1
}

free_port() {
  local port
  while :; do
    port=$((20000 + (RANDOM * 32768 + RANDOM) % 12000))
    case " ${PORTS[*]:-} " in *" $port "*) continue ;; esac
    if ! (exec 3<> "/dev/tcp/127.0.0.1/$port") 2>/dev/null; then
      PORTS+=("$port")
      PORT=$port
      return
    fi
  done
}
PORTS=()
free_port; MYSQL_PORT=$PORT
free_port; MARIADB_PORT=$PORT
free_port; POSTGRES_PORT=$PORT
free_port; CLICKHOUSE_PORT=$PORT
free_port; CLICKHOUSE_TCP_PORT=$PORT

accounts() {
  cat << SQL
CREATE DATABASE hawkeye;
CREATE USER 'hawkeye'@'%' IDENTIFIED BY '$PASSWORD';
GRANT ALL PRIVILEGES ON hawkeye.* TO 'hawkeye'@'%';
SQL
}

mysqld() {
  LD_LIBRARY_PATH=$SYSTEM_LIBS "$MYSQL/bin/mysqld" --no-defaults --basedir="$MYSQL" --datadir="$RUN/mysql" "$@"
}

mariadbd() {
  LD_LIBRARY_PATH=$MARIADB/libs:$SYSTEM_LIBS "$MARIADB/bin/mariadbd" --no-defaults --basedir="$MARIADB" \
    --lc-messages-dir="$MARIADB/share" --datadir="$RUN/mariadb" "$@"
}

prepare_mysql() {
  mysqld --initialize-insecure
}

prepare_mariadb() {
  mkdir "$RUN/mariadb"
  { printf 'CREATE DATABASE mysql;\nUSE mysql;\n'  # the bootstrap reads one statement a line
    cat "$MARIADB/share/mariadb_system_tables.sql" "$MARIADB/share/mariadb_performance_tables.sql" \
      "$MARIADB/share/mariadb_system_tables_data.sql"
  } | mariadbd --bootstrap --skip-grant-tables
}

prepare_postgres() {
  (umask 077; echo "$PASSWORD" > "$RUN/pw")
  "$POSTGRES/bin/initdb" -D "$RUN/postgres" -U hawkeye --pwfile="$RUN/pw" -A scram-sha-256 -E UTF8 --locale=C
}

prepare() {
  "prepare_$1" > "$RUN/$1.init" 2>&1 || { echo "engines: preparing $1 failed:" >&2; tail -20 "$RUN/$1.init" >&2; exit 1; }
}

prepare mysql & A=$!
prepare mariadb & B=$!
prepare postgres & D=$!
wait $A; wait $B; wait $D

accounts > "$RUN/accounts.sql"
start mysql env LD_LIBRARY_PATH="$SYSTEM_LIBS" "$MYSQL/bin/mysqld" --no-defaults --basedir="$MYSQL" \
  --datadir="$RUN/mysql" --bind-address=127.0.0.1 --port="$MYSQL_PORT" --socket="$RUN/mysql.sock" --mysqlx=OFF \
  --init-file="$RUN/accounts.sql"
MYSQL_PID=$!
start mariadb env LD_LIBRARY_PATH="$MARIADB/libs:$SYSTEM_LIBS" "$MARIADB/bin/mariadbd" --no-defaults \
  --basedir="$MARIADB" --lc-messages-dir="$MARIADB/share" --datadir="$RUN/mariadb" --bind-address=127.0.0.1 \
  --port="$MARIADB_PORT" --socket="$RUN/mariadb.sock" --init-file="$RUN/accounts.sql"
MARIADB_PID=$!
start postgres "$POSTGRES/bin/postgres" -D "$RUN/postgres" -c listen_addresses=127.0.0.1 -p "$POSTGRES_PORT" -k "$RUN"
POSTGRES_PID=$!

mkdir "$RUN/clickhouse"
cat > "$RUN/clickhouse/config.xml" << XML
<clickhouse>
  <logger><level>warning</level><console>1</console></logger>
  <listen_host>127.0.0.1</listen_host>
  <http_port>$CLICKHOUSE_PORT</http_port>
  <tcp_port>$CLICKHOUSE_TCP_PORT</tcp_port>
  <path>$RUN/clickhouse/data/</path>
  <tmp_path>$RUN/clickhouse/tmp/</tmp_path>
  <user_files_path>$RUN/clickhouse/files/</user_files_path>
  <format_schema_path>$RUN/clickhouse/formats/</format_schema_path>
  <mark_cache_size>67108864</mark_cache_size>
  <default_database>hawkeye</default_database>
  <users_config>users.xml</users_config>
</clickhouse>
XML
cat > "$RUN/clickhouse/users.xml" << XML
<clickhouse>
  <profiles><default/></profiles>
  <quotas><default/></quotas>
  <users>
    <hawkeye>
      <password>$PASSWORD</password>
      <networks><ip>127.0.0.1</ip></networks>
      <profile>default</profile>
      <quota>default</quota>
    </hawkeye>
  </users>
</clickhouse>
XML
start clickhouse env CLICKHOUSE_WATCHDOG_ENABLE=0 "$CLICKHOUSE" server --config-file="$RUN/clickhouse/config.xml"
CLICKHOUSE_PID=$!

printf '[client]\nuser=hawkeye\npassword=%s\nhost=127.0.0.1\n' "$PASSWORD" > "$RUN/client.cnf"
printf 'user = "hawkeye:%s"\n' "$PASSWORD" > "$RUN/curl.cnf"
chmod 600 "$RUN/client.cnf" "$RUN/curl.cnf"
ready mysql "$MYSQL_PID" "$MYSQL/bin/mysqladmin" --defaults-file="$RUN/client.cnf" --port="$MYSQL_PORT" status
ready mariadb "$MARIADB_PID" "$MYSQL/bin/mysqladmin" --defaults-file="$RUN/client.cnf" --port="$MARIADB_PORT" status
ready postgres "$POSTGRES_PID" "$POSTGRES/bin/pg_ctl" -D "$RUN/postgres" status
ready clickhouse "$CLICKHOUSE_PID" curl -fsS -K "$RUN/curl.cnf" \
  "http://127.0.0.1:$CLICKHOUSE_PORT/?database=hawkeye&query=SELECT%201"

export HAWKEYE_TEST_MYSQL="mysql://hawkeye:$PASSWORD@127.0.0.1:$MYSQL_PORT/hawkeye"
export HAWKEYE_TEST_MARIADB="mariadb://hawkeye:$PASSWORD@127.0.0.1:$MARIADB_PORT/hawkeye"
export HAWKEYE_TEST_POSTGRES="postgresql://hawkeye:$PASSWORD@127.0.0.1:$POSTGRES_PORT/postgres"
export HAWKEYE_TEST_COREPROTECT_MYSQL="mariadb://hawkeye:$PASSWORD@127.0.0.1:$MYSQL_PORT/hawkeye"
export HAWKEYE_TEST_COREPROTECT_CLICKHOUSE="http://hawkeye:$PASSWORD@127.0.0.1:$CLICKHOUSE_PORT/hawkeye"
export HAWKEYE_TEST_COREPROTECT_DUCKDB=1
export HAWKEYE_TEST_ALL=1
echo "engines: MySQL, MariaDB, PostgreSQL and ClickHouse are up" >&2
"$@"
