#!/usr/bin/env bash
# Checks the data export (PR-18) against real databases.
#
#   scripts/export-verify/verify.sh                       # PostgreSQL, MySQL, MariaDB and Oracle
#   scripts/export-verify/verify.sh postgresql mariadb    # only some of them
#
# For each database and for both kinds of script (data only, schema and data) it:
#   1. exports a Flowark that runs on the in-memory H2 database with the demo data and some awkward values,
#   2. loads the script into a new, empty database with the database's own client (psql, mysql, mariadb, sqlplus),
#      for "data only" after starting Flowark once on the empty database so that it creates its tables,
#   3. starts Flowark on that database and compares everything it returns with the source (compare.py).
#
# Needs Docker, Java 21, Python 3, curl and the API jar (./gradlew :apps:flowark-api-service:bootJar). The first run
# pulls the database images (Oracle's is about 3 GB) and waits for each database to start. Everything it starts is
# removed at the end. Set DOCKER to the docker command if it is not "docker".
set -uo pipefail
cd "$(dirname "$0")/../.."

DOCKER="${DOCKER:-docker}"
PY="${PYTHON:-python}"
JAR="${FLOWARK_JAR:-apps/flowark-api-service/build/libs/flowark-api-service-0.1.0-SNAPSHOT.jar}"
HERE="scripts/export-verify"
SOURCE_PORT="${SOURCE_PORT:-8095}"
APP_PORT="${APP_PORT:-8100}"
WORK="$(mktemp -d)"
CONTAINERS=()
FAILED=()

say() { echo; echo "=== $*"; }

# stops what listens on a port (the Flowark processes this script starts)
stop_port() {
  local pid
  if command -v taskkill >/dev/null 2>&1; then
    pid="$(netstat -ano | grep ":$1 .*LISTENING" | awk '{print $5}' | head -1)"
    [ -n "$pid" ] && taskkill //F //T //PID "$pid" >/dev/null 2>&1
  else
    fuser -k "$1/tcp" >/dev/null 2>&1
  fi
  sleep 2
}

cleanup() {
  stop_port "$APP_PORT"
  stop_port "$SOURCE_PORT"
  for c in "${CONTAINERS[@]:-}"; do [ -n "$c" ] && "$DOCKER" rm -f "$c" >/dev/null 2>&1; done
  rm -rf "$WORK"
}
trap cleanup EXIT

wait_for() { # url, seconds
  local i
  for ((i = 0; i < $2 / 2; i++)); do
    curl -s "$1" 2>/dev/null | grep -q UP && return 0
    sleep 2
  done
  return 1
}

app_start() { # profile, port, VAR=value...
  local profile="$1" port="$2"
  shift 2
  env "$@" java -Duser.timezone=UTC -jar "$JAR" ${profile:+--spring.profiles.active=$profile} --server.port="$port" \
    >"$WORK/app-$port.log" 2>&1 &
  if ! wait_for "http://localhost:$port/actuator/health" 180; then
    echo "Flowark did not start on port $port:"; tail -15 "$WORK/app-$port.log"; return 1
  fi
}

# ---- the databases -------------------------------------------------------------------------------------------------
# Each has: db_start, db_new NAME, db_load NAME FILE, db_app NAME (prints the profile and the variables for Flowark)

db_start() {
  local c="flowark-verify-$1"
  "$DOCKER" rm -f "$c" >/dev/null 2>&1
  CONTAINERS+=("$c")
  case "$1" in
    postgresql) "$DOCKER" run -d --name "$c" -e POSTGRES_USER=flowark -e POSTGRES_PASSWORD=flowark -e POSTGRES_DB=flowark \
                  -p 55432:5432 "${FLOWARK_PG_IMAGE:-postgres:17-alpine}" >/dev/null ;;
    mysql)      "$DOCKER" run -d --name "$c" -e MYSQL_ROOT_PASSWORD=root -e MYSQL_USER=flowark -e MYSQL_PASSWORD=flowark \
                  -e MYSQL_DATABASE=flowark -p 53306:3306 "${FLOWARK_MYSQL_IMAGE:-mysql:8.4}" >/dev/null ;;
    mariadb)    "$DOCKER" run -d --name "$c" -e MARIADB_ROOT_PASSWORD=root -e MARIADB_USER=flowark -e MARIADB_PASSWORD=flowark \
                  -e MARIADB_DATABASE=flowark -p 53307:3306 "${FLOWARK_MARIADB_IMAGE:-mariadb:11}" >/dev/null ;;
    oracle)     "$DOCKER" run -d --name "$c" -e ORACLE_PASSWORD=oracle -p 51521:1521 \
                  "${FLOWARK_ORACLE_IMAGE:-gvenzl/oracle-free:23-slim}" >/dev/null ;;
  esac || return 1
  local i
  for ((i = 0; i < 90; i++)); do
    case "$1" in
      postgresql) "$DOCKER" exec "$c" pg_isready -U flowark >/dev/null 2>&1 && return 0 ;;
      mysql)      "$DOCKER" exec "$c" mysqladmin ping -uroot -proot --silent >/dev/null 2>&1 && return 0 ;;
      mariadb)    "$DOCKER" exec "$c" mariadb-admin ping -uroot -proot --silent >/dev/null 2>&1 && return 0 ;;
      oracle)     "$DOCKER" logs "$c" 2>&1 | grep -q "DATABASE IS READY TO USE" && return 0 ;;
    esac
    sleep 3
  done
  echo "$1 did not become ready"; return 1
}

db_new() { # database, new empty database (Oracle: schema user)
  local c="flowark-verify-$1" n="$2"
  case "$1" in
    postgresql) "$DOCKER" exec "$c" psql -U flowark -d postgres -qc "DROP DATABASE IF EXISTS $n" -c "CREATE DATABASE $n" 2>&1 | grep -v NOTICE ;;
    mysql)      "$DOCKER" exec "$c" mysql -uroot -proot -e "DROP DATABASE IF EXISTS $n; CREATE DATABASE $n CHARACTER SET utf8mb4; GRANT ALL ON $n.* TO 'flowark'@'%'" 2>&1 | grep -v "Using a password" ;;
    mariadb)    "$DOCKER" exec "$c" mariadb -uroot -proot -e "DROP DATABASE IF EXISTS $n; CREATE DATABASE $n CHARACTER SET utf8mb4; GRANT ALL ON $n.* TO 'flowark'@'%'" 2>&1 ;;
    oracle)     printf 'BEGIN EXECUTE IMMEDIATE '"'"'DROP USER %s CASCADE'"'"'; EXCEPTION WHEN OTHERS THEN NULL; END;\n/\nCREATE USER %s IDENTIFIED BY flowark QUOTA UNLIMITED ON users;\nGRANT CREATE SESSION, CREATE TABLE, CREATE SEQUENCE TO %s;\nEXIT\n' "$n" "$n" "$n" \
                  | "$DOCKER" exec -i "$c" sqlplus -s sys/oracle@//localhost:1521/FREEPDB1 as sysdba 2>&1 | grep -E "ORA-|ERROR" ;;
  esac
  return 0
}

db_load() { # database, name, file: the script is run with the database's own client, the way a user would
  local c="flowark-verify-$1" n="$2" out="$WORK/load.log"
  case "$1" in
    postgresql) "$DOCKER" exec -i "$c" psql -U flowark -d "$n" -v ON_ERROR_STOP=1 -q <"$3" >"$out" 2>&1 ;;
    mysql)      "$DOCKER" exec -i "$c" mysql -uflowark -pflowark --default-character-set=utf8mb4 --database "$n" <"$3" >"$out" 2>&1 ;;
    mariadb)    "$DOCKER" exec -i "$c" mariadb -uflowark -pflowark --default-character-set=utf8mb4 "$n" <"$3" >"$out" 2>&1 ;;
    oracle)     "$DOCKER" exec -i "$c" sqlplus -s "$n/flowark@//localhost:1521/FREEPDB1" <"$3" >"$out" 2>&1 ;;
  esac
  local rc=$?
  if [ $rc -ne 0 ] || grep -qE "ORA-|^ERROR" "$out"; then echo "loading failed:"; head -8 "$out"; return 1; fi
}

db_app() { # database, name: the profile, then the variables
  case "$1" in
    postgresql) echo "postgres FLOWARK_PG_HOST=127.0.0.1 FLOWARK_PG_PORT=55432 FLOWARK_PG_DB=$2" ;;
    mysql)      echo "mysql FLOWARK_MYSQL_HOST=127.0.0.1 FLOWARK_MYSQL_PORT=53306 FLOWARK_MYSQL_DB=$2" ;;
    mariadb)    echo "mysql FLOWARK_DB_URL=jdbc:mariadb://127.0.0.1:53307/$2" ;;
    oracle)     echo "oracle FLOWARK_DB_URL=jdbc:oracle:thin:@//127.0.0.1:51521/FREEPDB1 FLOWARK_ORACLE_USER=$2 FLOWARK_ORACLE_PASSWORD=flowark" ;;
  esac
}

target_of() { [ "$1" = mariadb ] && echo mysql || echo "$1"; }

check() { # database, content
  local db="$1" content="$2" name="verify_$2" target script profile vars
  target="$(target_of "$db")"
  script="$WORK/$target-$content.sql"
  say "$db: $content"
  [ -s "$script" ] || curl -s -o "$script" "http://localhost:$SOURCE_PORT/api/v1/export/script?target=$target&content=$content"
  head -3 "$script" | tail -1
  db_new "$db" "$name"
  read -r profile vars <<<"$(db_app "$db" "$name")"
  if [ "$content" = data ]; then
    # data only: Flowark creates the tables on its first start, on the empty database
    app_start "$profile" "$APP_PORT" $vars || return 1
    stop_port "$APP_PORT"
  fi
  db_load "$db" "$name" "$script" || return 1
  app_start "$profile" "$APP_PORT" $vars || return 1
  "$PY" "$HERE/compare.py" "http://localhost:$SOURCE_PORT" "http://localhost:$APP_PORT"
  local rc=$?
  stop_port "$APP_PORT"
  return $rc
}

# ---- run -----------------------------------------------------------------------------------------------------------

[ -f "$JAR" ] || { echo "Build the API first: ./gradlew :apps:flowark-api-service:bootJar"; exit 2; }
databases=("$@")
[ ${#databases[@]} -eq 0 ] && databases=(postgresql mysql mariadb oracle)

say "the source: Flowark on in-memory H2 with the demo data and awkward values"
stop_port "$SOURCE_PORT"
app_start "" "$SOURCE_PORT" || exit 1
"$PY" "$HERE/awkward-data.py" "http://localhost:$SOURCE_PORT"

for db in "${databases[@]}"; do
  say "starting $db"
  if ! db_start "$db"; then FAILED+=("$db"); continue; fi
  for content in data full; do
    check "$db" "$content" || FAILED+=("$db/$content")
  done
done

echo
if [ ${#FAILED[@]} -eq 0 ]; then
  echo "ALL PASSED: ${databases[*]}, data only and schema and data"
else
  echo "FAILED: ${FAILED[*]}"
  exit 1
fi
