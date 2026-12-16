#!/usr/bin/env bash
# ==============================================================================
# ateng-solid-server 微服务三壳协同运维与构建管理脚本
#
# 管理 ateng-cloud 微服务三壳（ateng-solid-cloud-{system,auth,gateway}）：
#   - 启动/构建顺序: system (28102 + Triple 30102) -> auth (28101) -> gateway (28100)
#   - 优雅停止顺序:   gateway -> auth -> system
#   - 状态隔离文件:   cloud-{system,auth,gateway}.{pid,meta,log}
#
# 支持子命令：
#   start   [all|system|auth|gateway] [选项] [-- <单壳应用参数...>]
#   stop    [all|system|auth|gateway] [--force] [--stop-timeout 25]
#   restart [all|system|auth|gateway] [选项] [-- <单壳应用参数...>]
#   status  [all|system|auth|gateway]
#   logs    [all|system|auth|gateway] [-f|--follow] [-n|--lines 100] [--error]
#   build   [all|system|auth|gateway] [--clean] [--with-tests]
#   check   [all|system|auth|gateway] [选项]
#   help    显示帮助说明（无子命令时默认执行）
#
# @author Ateng
# @since 2026-11-29
# ==============================================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [[ "$(basename "$SCRIPT_DIR")" == "scripts" ]]; then
  BASE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
else
  BASE_DIR="$SCRIPT_DIR"
fi

ACTION=""
TARGET=""
OPT_PROFILE="${SPRING_PROFILES_ACTIVE:-dev}"
OPT_PORT=""
OPT_PORT_SET=false
OPT_MGMT_PORT=""
OPT_MGMT_PORT_SET=false
OPT_ENV_FILE="${SOLID_ENV_FILE:-}"
OPT_JAR="${APP_JAR:-}"
OPT_JAR_SET=false
OPT_JVM_OPTS="${JAVA_OPTS:-}"
OPT_JVM_OPTS_SET=false
OPT_APP_ARGS="${SOLID_APP_ARGS:-}"
OPT_APP_ARGS_SET=false
EXTRA_APP_ARGS=()
RESOLVED_JVM_OPTS_ARR=()
RESOLVED_APP_ARGS_ARR=()
CLOUD_LOG_STREAM_PIDS=()
CLOUD_LOG_STREAM_WINPIDS=()
OPT_LOG_DIR="${SOLID_CLOUD_LOG_DIR:-${SOLID_SERVER_LOG_DIR:-$BASE_DIR/logs}}"
OPT_PID_DIR="${SOLID_CLOUD_PID_DIR:-${SOLID_SERVER_PID_DIR:-$BASE_DIR/tmp/run}}"
OPT_BUILD=false
OPT_CLEAN=false
OPT_WITH_TESTS=false
OPT_FG=false
OPT_FORCE=false
OPT_SKIP_ENV_CHECK=false
OPT_START_TIMEOUT=180
OPT_STOP_TIMEOUT=25
OPT_FOLLOW=false
OPT_LINES=100
OPT_ERROR_LOG=false

if [[ -t 1 ]]; then
  C_RESET="\033[0m"
  C_BOLD="\033[1m"
  C_GREEN="\033[32m"
  C_YELLOW="\033[33m"
  C_RED="\033[31m"
  C_CYAN="\033[36m"
else
  C_RESET=""
  C_BOLD=""
  C_GREEN=""
  C_YELLOW=""
  C_RED=""
  C_CYAN=""
fi

log_info() { printf "%b[INFO]%b %s\n" "${C_CYAN}" "${C_RESET}" "$1"; }
log_ok() { printf "%b[OK]%b %s\n" "${C_GREEN}" "${C_RESET}" "$1"; }
log_warn() { printf "%b[WARN]%b %s\n" "${C_YELLOW}" "${C_RESET}" "$1" >&2; }
log_err() { printf "%b[ERROR]%b %s\n" "${C_RED}" "${C_RESET}" "$1" >&2; }

show_help() {
  cat <<'EOF'
用法: bash scripts/cloud.sh [子命令] [目标: all|system|auth|gateway] [选项] [-- <单壳应用参数...>]

无子命令时默认显示本帮助说明（查询状态请显式执行 status）。

子命令:
  start   [目标]    按 system -> auth -> gateway 顺序启动并等待 readiness 就绪
  stop    [目标]    按 gateway -> auth -> system 逆序优雅停止微服务进程
  restart [目标]    先逆序停止、再正序启动（可组合 --build）
  status  [目标]    查看各微服务壳运行状态、PID、端口、管理端口与日志文件
  logs    [目标]    查看日志（目标为 all 时按壳聚合查看或持续追踪）
  build   [目标]    编译打包微服务 Fat JAR（默认增量跳过测试）
  check   [目标]    前置巡检（JDK 21、配置、Nacos 可达性、Fat JAR 与端口状态）
  help              显示本帮助信息

目标别名:
  all               全部三壳（默认）
  system            系统服务壳 ateng-solid-cloud-system（28102 / prod 29102 / Triple 30102）
  auth              认证服务壳 ateng-solid-cloud-auth（28101 / prod 29101）
  gateway           边缘网关壳 ateng-solid-cloud-gateway（28100 / prod 29100）

常用选项（所有带值选项均同时支持 --opt val 与 --opt=val 写法）:
  -p, --profile <dev|prod>    激活 Spring Profile（默认: dev）
      --port <port>           指定单壳业务端口（仅单壳目标 system/auth/gateway 可用）
      --mgmt-port <port>      指定单壳 Actuator 管理端口（仅单壳目标可用）
      --env-file <path>       指定环境变量文件（不覆盖宿主机已导出变量）
      --jar <path>            指定单壳可执行 Fat JAR 路径（仅单壳目标可用）
      --jvm-opts "<opts>"     自定义 JVM 参数（覆盖 JAVA_OPTS 与默认堆大小）
      --app-args "<args>"     自定义 Spring Boot 应用运行参数（仅 start/restart 可用）
      --build                 启动或重启前自动重新构建 JAR
      --clean                 构建时附带 clean（默认增量编译）
      --with-tests            构建时执行测试套件（默认 -DskipTests）
      --fg                    单壳前台运行调试模式（仅单壳 start 可用）
      --force                 stop/restart 时强制清理未纳管的端口占用进程
      --skip-env-check        跳过本地/prod 必填环境变量校验
      --timeout <sec>         单壳启动就绪等待超时秒数（默认: 180）
      --stop-timeout <sec>    单壳优雅停机等待超时秒数（默认: 25）
  -f, --follow                logs 子命令持续追踪日志输出
  -n, --lines <num>           logs 子命令显示行数（默认: 100）
      --error                 logs 子命令切看 prod 模式错误日志 (*-error.log)
      --log-dir <dir>         覆盖日志目录（默认: <工程>/logs）
      --pid-dir <dir>         覆盖 PID 目录（默认: <工程>/tmp/run）
EOF
}

is_windows() {
  case "$(uname -s 2>/dev/null || echo unknown)" in
    MINGW*|MSYS*|CYGWIN*) return 0 ;;
    *) return 1 ;;
  esac
}

is_positive_int() {
  [[ "${1:-}" =~ ^[0-9]+$ ]] && [[ "$1" -gt 0 ]]
}

is_valid_port() {
  is_positive_int "${1:-}" && [[ "$1" -le 65535 ]]
}

validate_env_ports() {
  local pairs=(
    "SOLID_SYSTEM_PORT:${SOLID_SYSTEM_PORT:-}"
    "SOLID_AUTH_PORT:${SOLID_AUTH_PORT:-}"
    "SOLID_GATEWAY_PORT:${SOLID_GATEWAY_PORT:-}"
    "SOLID_SYSTEM_MANAGEMENT_PORT:${SOLID_SYSTEM_MANAGEMENT_PORT:-}"
    "SOLID_AUTH_MANAGEMENT_PORT:${SOLID_AUTH_MANAGEMENT_PORT:-}"
    "SOLID_GATEWAY_MANAGEMENT_PORT:${SOLID_GATEWAY_MANAGEMENT_PORT:-}"
    "SOLID_DUBBO_PORT:${SOLID_DUBBO_PORT:-}"
  )
  local item env_name env_val
  for item in "${pairs[@]}"; do
    env_name="${item%%:*}"
    env_val="${item#*:}"
    if [[ -n "$env_val" ]] && ! is_valid_port "$env_val"; then
      log_err "环境变量 $env_name 端口配置无效（必须为 1-65535 整数）: $env_val"
      exit 1
    fi
  done
}

to_native_path() {
  local path="$1"
  if is_windows && command -v cygpath >/dev/null 2>&1; then
    cygpath -m "$path"
  else
    printf '%s' "$path"
  fi
}

trim_spaces() {
  local s="$1"
  s="${s#"${s%%[![:space:]]*}"}"
  s="${s%"${s##*[![:space:]]}"}"
  printf '%s' "$s"
}

meta_get() {
  local file="$1"
  local target_key="$2"
  [[ -f "$file" ]] || return 0
  local line key val
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    [[ -z "$line" || "$line" == \#* ]] && continue
    key="${line%%=*}"
    val="${line#*=}"
    if [[ "$key" == "$target_key" ]]; then
      printf '%s' "$val"
      return 0
    fi
  done < "$file"
}

SPLIT_ARGS_RESULT=()

split_cli_args() {
  local raw="${1:-}"
  SPLIT_ARGS_RESULT=()
  local len=${#raw}
  local i=0
  local current=""
  local has_token=false
  local quote=""
  local ch=""
  local next_ch=""

  while [[ "$i" -lt "$len" ]]; do
    ch="${raw:i:1}"
    if [[ -n "$quote" ]]; then
      if [[ "$quote" == "'" ]]; then
        if [[ "$ch" == "'" ]]; then
          quote=""
        else
          current+="$ch"
        fi
      else
        if [[ "$ch" == '"' ]]; then
          quote=""
        elif [[ "$ch" == '\' ]]; then
          if [[ $((i + 1)) -ge "$len" ]]; then
            log_err "参数字符串末尾存在悬空转义符: $raw"
            exit 1
          fi
          next_ch="${raw:$((i + 1)):1}"
          case "$next_ch" in
            '"'|'\'|'$'|'`') current+="$next_ch" ;;
            *) current+="\\$next_ch" ;;
          esac
          i=$((i + 1))
        else
          current+="$ch"
        fi
      fi
    else
      case "$ch" in
        ' '|$'\t'|$'\n'|$'\r')
          if [[ "$has_token" == "true" ]]; then
            SPLIT_ARGS_RESULT+=("$current")
            current=""
            has_token=false
          fi
          ;;
        "'"|'"')
          quote="$ch"
          has_token=true
          ;;
        '\')
          if [[ $((i + 1)) -ge "$len" ]]; then
            log_err "参数字符串末尾存在悬空转义符: $raw"
            exit 1
          fi
          i=$((i + 1))
          current+="${raw:i:1}"
          has_token=true
          ;;
        *)
          current+="$ch"
          has_token=true
          ;;
      esac
    fi
    i=$((i + 1))
  done

  if [[ -n "$quote" ]]; then
    log_err "参数字符串引号未闭合: $raw"
    exit 1
  fi
  if [[ "$has_token" == "true" ]]; then
    SPLIT_ARGS_RESULT+=("$current")
  fi
}

resolve_ordered_shells() {
  local direction="${1:-forward}"
  if [[ "$TARGET" != "all" ]]; then
    printf '%s\n' "$TARGET"
    return 0
  fi
  if [[ "$direction" == "reverse" ]]; then
    printf '%s\n' "gateway" "auth" "system"
  else
    printf '%s\n' "system" "auth" "gateway"
  fi
}

shell_app_name() {
  printf 'ateng-solid-cloud-%s' "$1"
}

shell_module_path() {
  printf 'ateng-solid-cloud/ateng-solid-cloud-%s' "$1"
}

shell_color() {
  case "$1" in
    system) printf '%s' "${C_CYAN}" ;;
    auth) printf '%s' "${C_GREEN}" ;;
    gateway) printf '%s' "${C_YELLOW}" ;;
    *) printf '%s' "${C_CYAN}" ;;
  esac
}

shell_default_port() {
  case "$1" in
    system) printf '%s' "${SOLID_SYSTEM_PORT:-28102}" ;;
    auth) printf '%s' "${SOLID_AUTH_PORT:-28101}" ;;
    gateway) printf '%s' "${SOLID_GATEWAY_PORT:-28100}" ;;
  esac
}

shell_default_mgmt_port() {
  case "$1" in
    system) printf '%s' "${SOLID_SYSTEM_MANAGEMENT_PORT:-29102}" ;;
    auth) printf '%s' "${SOLID_AUTH_MANAGEMENT_PORT:-29101}" ;;
    gateway) printf '%s' "${SOLID_GATEWAY_MANAGEMENT_PORT:-29100}" ;;
  esac
}

shell_rpc_port() {
  case "$1" in
    system) printf '%s' "${SOLID_DUBBO_PORT:-30102}" ;;
    *) printf '' ;;
  esac
}

shell_required_prod_vars() {
  case "$1" in
    gateway)
      printf '%s\n' "SOLID_NACOS_SERVER" "SOLID_REDIS_HOST" "SOLID_REDIS_PASSWORD"
      ;;
    auth)
      printf '%s\n' "SOLID_NACOS_SERVER" "SOLID_REDIS_HOST" "SOLID_REDIS_PASSWORD" "SOLID_AUTH_SESSION_HANDLE_SECRET"
      ;;
    system)
      printf '%s\n' "SOLID_NACOS_SERVER" "SOLID_DB_URL" "SOLID_DB_USERNAME" "SOLID_DB_PASSWORD" \
        "SOLID_REDIS_HOST" "SOLID_REDIS_PASSWORD" "SOLID_CRYPTO_SECRET_KEY" \
        "SOLID_S3_ENDPOINT" "SOLID_S3_BUCKET" "SOLID_S3_ACCESS_KEY" "SOLID_S3_SECRET_KEY"
      ;;
  esac
}

validate_runtime_args() {
  if [[ "$OPT_PROFILE" != "dev" && "$OPT_PROFILE" != "prod" ]]; then
    log_err "不支持的 Profile: $OPT_PROFILE（仅支持 dev 或 prod）"
    exit 1
  fi

  if [[ "$ACTION" != "help" ]]; then
    validate_env_ports
  fi

  if [[ "$TARGET" == "all" ]]; then
    if [[ "$OPT_PORT_SET" == "true" ]]; then
      log_err "--port 仅支持单壳目标（system / auth / gateway），全壳模式下请通过环境变量 SOLID_SYSTEM_PORT / SOLID_AUTH_PORT / SOLID_GATEWAY_PORT 指定"
      exit 1
    fi
    if [[ "$OPT_MGMT_PORT_SET" == "true" ]]; then
      log_err "--mgmt-port 仅支持单壳目标（system / auth / gateway），全壳模式下请通过环境变量指定"
      exit 1
    fi
    if [[ "$OPT_JAR_SET" == "true" ]]; then
      log_err "--jar 仅支持单壳目标（system / auth / gateway）"
      exit 1
    fi
    if [[ "$OPT_FG" == "true" ]]; then
      log_err "--fg 前台模式仅支持单壳目标（system / auth / gateway）"
      exit 1
    fi
    if [[ "${#EXTRA_APP_ARGS[@]}" -gt 0 ]]; then
      log_err "目标为 all 时不支持末尾 -- 透传参数，请指定单壳目标或使用 --app-args"
      exit 1
    fi
  fi

  if [[ "$OPT_FG" == "true" && "$ACTION" != "start" ]]; then
    log_err "--fg 前台模式仅支持 start 子命令"
    exit 1
  fi

  if [[ "$OPT_APP_ARGS_SET" == "true" || "${#EXTRA_APP_ARGS[@]}" -gt 0 ]]; then
    if [[ "$ACTION" != "start" && "$ACTION" != "restart" ]]; then
      log_err "仅 start / restart 支持通过 --app-args 或 -- 传入应用运行参数（当前子命令: $ACTION）"
      exit 1
    fi
  fi

  if [[ "$ACTION" != "start" && "$ACTION" != "restart" ]]; then
    return 0
  fi

  RESOLVED_JVM_OPTS_ARR=()
  if [[ -n "$OPT_JVM_OPTS" ]]; then
    split_cli_args "$OPT_JVM_OPTS"
    if [[ "${#SPLIT_ARGS_RESULT[@]}" -gt 0 ]]; then
      RESOLVED_JVM_OPTS_ARR=("${SPLIT_ARGS_RESULT[@]}")
    fi
  fi

  local item
  if [[ "${#RESOLVED_JVM_OPTS_ARR[@]}" -gt 0 ]]; then
    for item in "${RESOLVED_JVM_OPTS_ARR[@]}"; do
      case "$item" in
        -Dserver.port|-Dserver.port=*|-Dmanagement.server.port|-Dmanagement.server.port=*|-Dspring.profiles.active|-Dspring.profiles.active=*)
          log_err "检测到与脚本主参数冲突的 JVM 属性 ($item)，请统一使用 --port / --mgmt-port / -p"
          exit 1
          ;;
      esac
    done
  fi

  RESOLVED_APP_ARGS_ARR=()
  if [[ -n "$OPT_APP_ARGS" ]]; then
    split_cli_args "$OPT_APP_ARGS"
    if [[ "${#SPLIT_ARGS_RESULT[@]}" -gt 0 ]]; then
      RESOLVED_APP_ARGS_ARR=("${SPLIT_ARGS_RESULT[@]}")
    fi
  fi
  if [[ "${#EXTRA_APP_ARGS[@]}" -gt 0 ]]; then
    RESOLVED_APP_ARGS_ARR+=("${EXTRA_APP_ARGS[@]}")
  fi

  if [[ "${#RESOLVED_APP_ARGS_ARR[@]}" -gt 0 ]]; then
    for item in "${RESOLVED_APP_ARGS_ARR[@]}"; do
      case "$item" in
        --server.port|--server.port=*|--management.server.port|--management.server.port=*|--spring.profiles.active|--spring.profiles.active=*)
          log_err "检测到与脚本主参数冲突的 Spring Boot 参数 ($item)，请统一使用 --port / --mgmt-port / -p"
          exit 1
          ;;
      esac
    done
  fi
}

load_env_file() {
  local env_file="$1"
  local line key val first_char last_char
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    line="$(trim_spaces "$line")"
    [[ -z "$line" || "$line" == \#* ]] && continue
    if [[ "$line" == export\ * ]]; then
      line="$(trim_spaces "${line#export }")"
    fi
    [[ "$line" == *=* ]] || continue
    key="$(trim_spaces "${line%%=*}")"
    val="$(trim_spaces "${line#*=}")"
    if [[ ! "$key" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]]; then
      log_warn "忽略非法环境变量名: $key ($env_file)"
      continue
    fi
    if [[ "${#val}" -ge 2 ]]; then
      first_char="${val:0:1}"
      last_char="${val: -1}"
      if [[ ( "$first_char" == '"' && "$last_char" == '"' ) || ( "$first_char" == "'" && "$last_char" == "'" ) ]]; then
        val="${val:1:${#val}-2}"
      fi
    fi
    if [[ -z "${!key+x}" ]]; then
      export "${key}=${val}"
    fi
  done < "$env_file"
}

load_windows_solid_env() {
  is_windows || return 0
  command -v powershell.exe >/dev/null 2>&1 || return 0

  local loaded_count=0
  local line key val
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    [[ "$line" == *=* ]] || continue
    key="${line%%=*}"
    val="${line#*=}"
    [[ "$key" =~ ^SOLID_[A-Za-z0-9_]*$ ]] || continue
    if [[ -z "${!key+x}" ]]; then
      export "${key}=${val}"
      loaded_count=$((loaded_count + 1))
    fi
  done < <(powershell.exe -NoProfile -NonInteractive -Command '
    foreach ($scope in @("User", "Machine")) {
      $vars = [Environment]::GetEnvironmentVariables($scope)
      foreach ($k in $vars.Keys) {
        if ($k -like "SOLID_*") {
          $v = [string]$vars[$k]
          if ($v -notmatch "[\r\n]") {
            [Console]::Out.WriteLine("$k=$v")
          }
        }
      }
    }
  ' 2>/dev/null || true)

  if [[ "$loaded_count" -gt 0 ]]; then
    log_info "已从 Windows 用户/系统环境变量补齐 ${loaded_count} 项未继承的 SOLID_* 配置"
  fi
}

resolve_and_load_env() {
  if [[ -n "$OPT_ENV_FILE" ]]; then
    if [[ ! -f "$OPT_ENV_FILE" ]]; then
      log_err "指定的环境变量文件不存在: $OPT_ENV_FILE"
      exit 1
    fi
    load_env_file "$OPT_ENV_FILE"
    log_info "已加载环境变量文件: $OPT_ENV_FILE"
  elif [[ "$OPT_PROFILE" == "prod" ]]; then
    local candidate
    for candidate in "$BASE_DIR/.env.prod" "$BASE_DIR/.env" "$SCRIPT_DIR/.env.prod" "$SCRIPT_DIR/.env"; do
      if [[ -f "$candidate" ]]; then
        load_env_file "$candidate"
        log_info "已自动加载环境变量文件: $candidate"
        break
      fi
    done
  fi

  if [[ "$OPT_PROFILE" != "prod" ]]; then
    load_windows_solid_env
  fi

  validate_env_ports
}

format_url_host() {
  local host="${1:-127.0.0.1}"
  if [[ "$host" == *:* && "$host" != \[*\] ]]; then
    printf '[%s]' "$host"
  else
    printf '%s' "$host"
  fi
}

resolve_shell_port() {
  local shell="$1"
  if [[ "$OPT_PORT_SET" == "true" ]]; then
    printf '%s' "$OPT_PORT"
  else
    shell_default_port "$shell"
  fi
}

resolve_shell_mgmt_endpoint() {
  local shell="$1"
  local biz_port="$2"
  local mgmt_port=""
  if [[ "$OPT_MGMT_PORT_SET" == "true" ]]; then
    mgmt_port="$OPT_MGMT_PORT"
  elif [[ "$OPT_PROFILE" == "prod" ]]; then
    mgmt_port="$(shell_default_mgmt_port "$shell")"
  else
    mgmt_port="$biz_port"
  fi

  if ! is_positive_int "$mgmt_port"; then
    log_err "Actuator 管理端口配置无效（必须为正整数）: $mgmt_port"
    exit 1
  fi
  RESOLVED_MGMT_PORT="$mgmt_port"

  local mgmt_host="127.0.0.1"
  if [[ "$OPT_PROFILE" == "prod" ]]; then
    mgmt_host="${SOLID_MANAGEMENT_ADDRESS:-127.0.0.1}"
  fi
  case "$mgmt_host" in
    ""|"0.0.0.0"|"::"|"[::]"|"*")
      mgmt_host="127.0.0.1"
      ;;
  esac
  RESOLVED_MGMT_HOST="$mgmt_host"
}

get_java_major() {
  local ver_line major
  ver_line="$(java -version 2>&1 | head -n 1 | tr -d '\r')"
  major="$(printf '%s\n' "$ver_line" | sed -n 's/.*"\([0-9][0-9]*\).*/\1/p')"
  printf '%s' "${major:-0}"
}

is_source_repo() {
  [[ -f "$BASE_DIR/pom.xml" ]] && [[ -d "$BASE_DIR/ateng-solid-cloud" ]]
}

check_toolchain() {
  if ! command -v java >/dev/null 2>&1; then
    log_err "未检测到 java 命令，请先安装并配置 OpenJDK 21+"
    return 1
  fi
  local major
  major="$(get_java_major)"
  if [[ "$major" -lt 21 ]]; then
    log_err "Java 版本过低（要求 21+，当前主版本: $major）"
    return 1
  fi
  log_ok "Java 基线就绪: $(java -version 2>&1 | head -n 1 | tr -d '\r')"

  if is_source_repo; then
    if command -v mvn >/dev/null 2>&1; then
      log_ok "Maven 基线就绪: $(mvn -v 2>&1 | head -n 1 | tr -d '\r')"
    else
      log_warn "未检测到 mvn 命令（直接运行已有 JAR 不受影响，重编构建需要 Maven 3.9+）"
    fi
  fi
}

strip_yaml_comments_into() {
  local line="$1"
  local __out_var="$2"
  local len=${#line}
  local in_single=0 in_double=0
  local i=0 ch prev=""
  while [[ "$i" -lt "$len" ]]; do
    ch="${line:$i:1}"
    if [[ "$in_single" -eq 1 ]]; then
      if [[ "$ch" == "'" ]]; then
        in_single=0
      fi
    elif [[ "$in_double" -eq 1 ]]; then
      if [[ "$ch" == '\' ]]; then
        i=$((i + 2))
        prev=""
        continue
      elif [[ "$ch" == '"' ]]; then
        in_double=0
      fi
    else
      if [[ "$ch" == "'" ]]; then
        in_single=1
      elif [[ "$ch" == '"' ]]; then
        in_double=1
      elif [[ "$ch" == '#' ]] && [[ "$i" -eq 0 || "$prev" == " " || "$prev" == $'\t' ]]; then
        printf -v "$__out_var" '%s' "${line:0:$i}"
        return 0
      fi
    fi
    prev="$ch"
    i=$((i + 1))
  done
  printf -v "$__out_var" '%s' "$line"
}

collect_missing_placeholders_in_text() {
  local text="$1"
  local __acc_var="$2"
  local pos=0 len=${#text}
  local start body var_name default_val depth j ch has_default

  while [[ "$pos" -lt "$len" ]]; do
    if [[ "${text:$pos:2}" == '${' ]]; then
      start=$((pos + 2))
      depth=1
      j="$start"
      while [[ "$j" -lt "$len" && "$depth" -gt 0 ]]; do
        ch="${text:$j:1}"
        if [[ "$ch" == '$' && "${text:$((j + 1)):1}" == '{' ]]; then
          depth=$((depth + 1))
          j=$((j + 2))
          continue
        elif [[ "$ch" == '}' ]]; then
          depth=$((depth - 1))
          if [[ "$depth" -eq 0 ]]; then
            break
          fi
        fi
        j=$((j + 1))
      done

      if [[ "$depth" -eq 0 ]]; then
        body="${text:$start:$((j - start))}"
        if [[ "$body" == *:* ]]; then
          var_name="${body%%:*}"
          default_val="${body#*:}"
          has_default=1
        else
          var_name="$body"
          default_val=""
          has_default=0
        fi

        if [[ "$var_name" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]]; then
          if [[ -z "${!var_name:-}" ]]; then
            if [[ "$has_default" -eq 1 ]]; then
              if [[ "$default_val" == *'${'* ]]; then
                collect_missing_placeholders_in_text "$default_val" "$__acc_var"
              fi
            else
              printf -v "$__acc_var" '%s%s\n' "${!__acc_var}" "$var_name"
            fi
          fi
        fi
        pos=$((j + 1))
        continue
      fi
    fi
    pos=$((pos + 1))
  done
}

collect_missing_yaml_placeholders() {
  local yaml_file="$1"
  local raw_line clean_line=""
  local _collected_missing=""
  while IFS= read -r raw_line || [[ -n "$raw_line" ]]; do
    raw_line="${raw_line%$'\r'}"
    if [[ "$raw_line" != *'${'* ]]; then
      continue
    fi
    strip_yaml_comments_into "$raw_line" clean_line
    if [[ -z "${clean_line//[[:space:]]/}" ]]; then
      continue
    fi
    collect_missing_placeholders_in_text "$clean_line" _collected_missing
  done < "$yaml_file"
  if [[ -n "$_collected_missing" ]]; then
    printf '%s' "$_collected_missing" | sed '/^$/d' | sort -u
  fi
}

check_profile_config() {
  if [[ "$OPT_PROFILE" == "dev" ]] && is_source_repo; then
    local cloud_local_yml="$BASE_DIR/ateng-solid-cloud/application-cloud-local.yml"
    if [[ -f "$cloud_local_yml" ]]; then
      log_ok "已检测到本地共享配置: ateng-solid-cloud/application-cloud-local.yml"
      if [[ "$OPT_SKIP_ENV_CHECK" == "false" ]]; then
        local missing_local=()
        local var_name
        while IFS= read -r var_name; do
          [[ -n "$var_name" ]] || continue
          missing_local+=("$var_name")
        done < <(collect_missing_yaml_placeholders "$cloud_local_yml")
        if [[ "${#missing_local[@]}" -gt 0 ]]; then
          log_err "application-cloud-local.yml 中引用了以下未设置且无默认值的环境变量："
          for var_name in "${missing_local[@]}"; do
            printf '  - %s\n' "$var_name" >&2
          done
          log_err "请导出上述变量或通过 --env-file <path> 传入（如确需跳过校验请附加 --skip-env-check）"
          return 1
        fi
      fi
    else
      log_warn "未检测到本地共享配置 ateng-solid-cloud/application-cloud-local.yml（可通过环境变量或 Nacos 提供凭据；建议从 application-cloud-local.example.yml 复制）"
    fi
  fi

  if [[ "$OPT_PROFILE" == "prod" ]] && [[ "$OPT_SKIP_ENV_CHECK" == "false" ]]; then
    local missing=()
    local shells shell var_name existing seen
    shells="$(resolve_ordered_shells forward)"
    while IFS= read -r shell; do
      [[ -n "$shell" ]] || continue
      while IFS= read -r var_name; do
        [[ -n "$var_name" ]] || continue
        if [[ -z "${!var_name:-}" ]]; then
          seen=false
          if [[ "${#missing[@]}" -gt 0 ]]; then
            for existing in "${missing[@]}"; do
              if [[ "$existing" == "$var_name" ]]; then
                seen=true
                break
              fi
            done
          fi
          if [[ "$seen" == "false" ]]; then
            missing+=("$var_name")
          fi
        fi
      done < <(shell_required_prod_vars "$shell")
    done <<< "$shells"

    if [[ "${#missing[@]}" -gt 0 ]]; then
      log_err "prod 模式缺失以下必填环境变量（application-prod.yml 零默认值 Fail-Fast）："
      for var_name in "${missing[@]}"; do
        printf '  - %s\n' "$var_name" >&2
      done
      log_err "请导出上述变量或通过 --env-file <path> 传入（如确需跳过校验请附加 --skip-env-check）"
      return 1
    fi
    log_ok "prod 模式目标微服务壳必填环境变量校验通过"
  fi
}

resolve_nacos_addrs() {
  if [[ -n "${SOLID_NACOS_SERVER:-}" ]]; then
    printf '%s' "$SOLID_NACOS_SERVER"
    return 0
  fi
  local cloud_local_yml="$BASE_DIR/ateng-solid-cloud/application-cloud-local.yml"
  if [[ "$OPT_PROFILE" == "dev" && -f "$cloud_local_yml" ]]; then
    local raw_addr
    raw_addr="$(grep -E '^[[:space:]]*server-addr:' "$cloud_local_yml" | head -n 1 | sed -E 's/^[[:space:]]*server-addr:[[:space:]]*//; s/[[:space:]]+#.*$//; s/^["'\'']//; s/["'\'']$//' || true)"
    if [[ -n "$raw_addr" ]]; then
      if [[ "$raw_addr" =~ ^\$\{[A-Za-z0-9_]+:([^}]+)\}$ ]]; then
        raw_addr="${BASH_REMATCH[1]}"
      fi
      if [[ -n "$raw_addr" && "$raw_addr" != \$\{* && "$raw_addr" != YOUR_* ]]; then
        printf '%s' "$raw_addr"
        return 0
      fi
    fi
  fi
  printf '127.0.0.1:8848'
}

probe_tcp_endpoint() {
  local host="$1"
  local port="$2"
  if command -v timeout >/dev/null 2>&1; then
    if timeout 3 bash -c 'exec 3<>"/dev/tcp/$1/$2"' _ "$host" "$port" 2>/dev/null; then
      return 0
    fi
  elif command -v nc >/dev/null 2>&1; then
    if nc -z -w 3 "$host" "$port" >/dev/null 2>&1; then
      return 0
    fi
  elif command -v curl >/dev/null 2>&1; then
    if curl -sS --connect-timeout 3 "telnet://${host}:${port}" >/dev/null 2>&1; then
      return 0
    fi
  else
    if (exec 3<>"/dev/tcp/${host}/${port}") >/dev/null 2>&1; then
      exec 3>&- 3<&- || true
      return 0
    fi
  fi
  return 1
}

check_nacos_reachable() {
  local nacos_addrs entry host port
  nacos_addrs="$(resolve_nacos_addrs)"
  local addr_list=()
  IFS=',' read -r -a addr_list <<< "$nacos_addrs"

  for entry in "${addr_list[@]}"; do
    entry="$(trim_spaces "$entry")"
    [[ -n "$entry" ]] || continue
    entry="${entry#http://}"
    entry="${entry#https://}"
    entry="${entry%%/*}"

    if [[ "$entry" =~ ^\[([^\]]+)\]:([0-9]+)$ ]]; then
      host="${BASH_REMATCH[1]}"
      port="${BASH_REMATCH[2]}"
    elif [[ "$entry" =~ ^\[([^\]]+)\]$ ]]; then
      host="${BASH_REMATCH[1]}"
      port="8848"
    elif [[ "$entry" == *:* ]]; then
      host="${entry%%:*}"
      port="${entry##*:}"
    else
      host="$entry"
      port="8848"
    fi

    if [[ -n "$host" ]] && is_positive_int "$port" && probe_tcp_endpoint "$host" "$port"; then
      log_ok "Nacos 服务可达: ${host}:${port}"
      return 0
    fi
  done

  log_err "无法连接 Nacos 服务 ($nacos_addrs)，请先启动 Nacos 或通过 SOLID_NACOS_SERVER 指定有效地址"
  return 1
}

find_jar_for_shell() {
  local shell="$1"
  if [[ "$OPT_JAR_SET" == "true" ]]; then
    if [[ -f "$OPT_JAR" ]]; then
      printf '%s' "$OPT_JAR"
      return 0
    fi
    return 1
  fi

  local app_prefix
  app_prefix="$(shell_app_name "$shell")"
  local search_dirs=()
  local module_rel module_target
  module_rel="$(shell_module_path "$shell")"
  module_target="$BASE_DIR/${module_rel}/target"
  if [[ -d "$module_target" ]]; then
    search_dirs+=("$module_target")
  fi
  search_dirs+=("$BASE_DIR/dist" "$BASE_DIR" "$BASE_DIR/lib" "$SCRIPT_DIR")

  local prev_nullglob=false
  if shopt -q nullglob; then
    prev_nullglob=true
  fi
  shopt -s nullglob

  local dir f found=""
  for dir in "${search_dirs[@]}"; do
    [[ -d "$dir" ]] || continue
    for f in "$dir"/"${app_prefix}"-*.jar; do
      case "$f" in
        *.jar.original|*-sources.jar|*-javadoc.jar) continue ;;
      esac
      if [[ -z "$found" || "$f" -nt "$found" ]]; then
        found="$f"
      fi
    done
    if [[ -n "$found" ]]; then
      break
    fi
  done

  if [[ "$prev_nullglob" == "false" ]]; then
    shopt -u nullglob
  fi

  if [[ -n "$found" ]]; then
    printf '%s' "$found"
    return 0
  fi
  return 1
}

get_port_pids() {
  local port="$1"
  if is_windows; then
    netstat -ano -p tcp 2>/dev/null | tr -d '\r' | awk -v p=":${port}" '
      $1 == "TCP" && $4 == "LISTENING" {
        plen = length(p)
        alen = length($2)
        if (alen > plen && substr($2, alen - plen + 1) == p && $5 ~ /^[0-9]+$/) {
          print $5
        }
      }
    ' | sort -u
    return 0
  fi

  if command -v lsof >/dev/null 2>&1; then
    lsof -nP -iTCP:"$port" -sTCP:LISTEN -t 2>/dev/null | sort -u || true
  elif command -v ss >/dev/null 2>&1; then
    ss -tlnp 2>/dev/null | awk -v p=":${port}" '
      $1 == "LISTEN" {
        plen = length(p)
        alen = length($4)
        if (alen > plen && substr($4, alen - plen + 1) == p) {
          line = $0
          while (match(line, /pid=[0-9]+/)) {
            pid = substr(line, RSTART + 4, RLENGTH - 4)
            print pid
            line = substr(line, RSTART + RLENGTH)
          }
        }
      }
    ' | sort -u
  elif command -v netstat >/dev/null 2>&1; then
    netstat -tlnp 2>/dev/null | awk -v p=":${port}" '
      $6 == "LISTEN" {
        plen = length(p)
        alen = length($4)
        if (alen > plen && substr($4, alen - plen + 1) == p) {
          split($7, arr, "/")
          if (arr[1] ~ /^[0-9]+$/) print arr[1]
        }
      }
    ' | sort -u
  fi
}

is_port_listening() {
  local port="$1"
  local pids
  pids="$(get_port_pids "$port" || true)"
  if [[ -n "$pids" ]]; then
    return 0
  fi
  if ! is_windows && ! command -v lsof >/dev/null 2>&1 && ! command -v ss >/dev/null 2>&1 && ! command -v netstat >/dev/null 2>&1; then
    if (echo >/dev/tcp/127.0.0.1/"$port") >/dev/null 2>&1; then
      return 0
    fi
  fi
  return 1
}

get_winpid_for_msys_pid() {
  local msys_pid="$1"
  local tries=0
  local winpid=""
  while [[ "$tries" -lt 3 ]]; do
    winpid="$(ps -W -p "$msys_pid" 2>/dev/null | awk 'NR==2 {print $4}' || true)"
    if [[ "$winpid" =~ ^[0-9]+$ ]]; then
      printf '%s' "$winpid"
      return 0
    fi
    tries=$((tries + 1))
    sleep 1
  done
}

is_pid_alive() {
  local msys_pid="${1:-}"
  local winpid="${2:-}"
  if [[ -n "$msys_pid" ]] && kill -0 "$msys_pid" 2>/dev/null; then
    return 0
  fi
  if is_windows && [[ -n "$winpid" ]]; then
    if ps -W 2>/dev/null | awk -v wp="$winpid" '$4 == wp { found=1 } END { exit !found }'; then
      return 0
    fi
  fi
  return 1
}

kill_windows_pid_tree() {
  local winpid="$1"
  local force="${2:-false}"
  [[ -n "$winpid" ]] || return 0
  if [[ "$force" == "true" ]]; then
    taskkill //PID "$winpid" //T //F >/dev/null 2>&1 || true
  else
    taskkill //PID "$winpid" //T >/dev/null 2>&1
  fi
}

stop_process_gracefully() {
  local shell_name="$1"
  local msys_pid="${2:-}"
  local winpid="${3:-}"
  local port_pid="${4:-}"
  local timeout="$5"

  if is_windows; then
    local target_wp="${winpid:-$port_pid}"
    local wm_close_ok=false
    if [[ -n "$target_wp" ]] && kill_windows_pid_tree "$target_wp" false; then
      wm_close_ok=true
    elif [[ -n "$msys_pid" ]]; then
      kill -TERM "$msys_pid" 2>/dev/null || true
    fi

    local wait_limit="$timeout"
    if [[ "$wm_close_ok" == "false" ]] && [[ "$wait_limit" -gt 5 ]]; then
      wait_limit=5
    fi

    local elapsed=0
    while [[ "$elapsed" -lt "$wait_limit" ]]; do
      if ! is_pid_alive "$msys_pid" "$winpid" && { [[ -z "$port_pid" ]] || ! is_pid_alive "" "$port_pid"; }; then
        return 0
      fi
      sleep 1
      elapsed=$((elapsed + 1))
    done

    if is_pid_alive "$msys_pid" "$winpid" || { [[ -n "$port_pid" ]] && is_pid_alive "" "$port_pid"; }; then
      log_warn "${shell_name} 优雅停机超时，强制终止进程树..."
      [[ -n "$winpid" ]] && kill_windows_pid_tree "$winpid" true
      [[ -n "$port_pid" && "$port_pid" != "$winpid" ]] && kill_windows_pid_tree "$port_pid" true
      [[ -n "$msys_pid" ]] && kill -KILL "$msys_pid" 2>/dev/null || true
      sleep 1
    fi
    return 0
  fi

  if [[ -n "$msys_pid" ]]; then
    kill -TERM "$msys_pid" 2>/dev/null || true
  fi
  if [[ -n "$port_pid" && "$port_pid" != "$msys_pid" ]]; then
    kill -TERM "$port_pid" 2>/dev/null || true
  fi

  local elapsed=0
  while [[ "$elapsed" -lt "$timeout" ]]; do
    if ! is_pid_alive "$msys_pid" "" && { [[ -z "$port_pid" ]] || ! is_pid_alive "$port_pid" ""; }; then
      return 0
    fi
    sleep 1
    elapsed=$((elapsed + 1))
  done

  log_warn "${shell_name} 优雅停机超时 (${timeout}s)，执行 SIGKILL 强杀..."
  [[ -n "$msys_pid" ]] && kill -KILL "$msys_pid" 2>/dev/null || true
  [[ -n "$port_pid" && "$port_pid" != "$msys_pid" ]] && kill -KILL "$port_pid" 2>/dev/null || true
  sleep 1
}

read_shell_state() {
  local shell="$1"
  PID_FILE="$OPT_PID_DIR/cloud-${shell}.pid"
  META_FILE="$OPT_PID_DIR/cloud-${shell}.meta"
  CONSOLE_LOG="$OPT_LOG_DIR/cloud-${shell}.log"

  STATE_PID=""
  STATE_WINPID=""
  STATE_PORT_PID=""
  STATE_PORT="$(resolve_shell_port "$shell")"
  STATE_MGMT_PORT=""
  STATE_MGMT_HOST=""
  STATE_RPC_PORT="$(shell_rpc_port "$shell")"
  STATE_PROFILE="$OPT_PROFILE"
  STATE_LOG="$CONSOLE_LOG"
  STATE_STARTED_AT=""

  if [[ -f "$PID_FILE" ]]; then
    STATE_PID="$(tr -d '[:space:]' < "$PID_FILE" || true)"
  fi
  if [[ -f "$META_FILE" ]]; then
    local val
    val="$(meta_get "$META_FILE" "WINPID")"
    [[ -n "$val" ]] && STATE_WINPID="$val"
    val="$(meta_get "$META_FILE" "PORT_PID")"
    [[ -n "$val" ]] && STATE_PORT_PID="$val"
    val="$(meta_get "$META_FILE" "PORT")"
    [[ -n "$val" ]] && STATE_PORT="$val"
    val="$(meta_get "$META_FILE" "MGMT_PORT")"
    [[ -n "$val" ]] && STATE_MGMT_PORT="$val"
    val="$(meta_get "$META_FILE" "MGMT_HOST")"
    [[ -n "$val" ]] && STATE_MGMT_HOST="$val"
    val="$(meta_get "$META_FILE" "RPC_PORT")"
    [[ -n "$val" ]] && STATE_RPC_PORT="$val"
    val="$(meta_get "$META_FILE" "PROFILE")"
    [[ -n "$val" ]] && STATE_PROFILE="$val"
    val="$(meta_get "$META_FILE" "LOG_FILE")"
    [[ -n "$val" ]] && STATE_LOG="$val"
    val="$(meta_get "$META_FILE" "STARTED_AT")"
    [[ -n "$val" ]] && STATE_STARTED_AT="$val"
  fi
}

clear_shell_state() {
  local shell="$1"
  rm -f "$OPT_PID_DIR/cloud-${shell}.pid" "$OPT_PID_DIR/cloud-${shell}.meta"
}

write_shell_state() {
  local shell="$1"
  local msys_pid="$2"
  local winpid="$3"
  local port_pid="$4"
  local biz_port="$5"
  local rpc_port="$6"
  local jar_path="$7"
  local started_at
  started_at="$(date '+%Y-%m-%d %H:%M:%S')"

  mkdir -p "$OPT_PID_DIR"
  printf '%s\n' "$msys_pid" > "$OPT_PID_DIR/cloud-${shell}.pid"
  cat > "$OPT_PID_DIR/cloud-${shell}.meta" <<EOF
PID=$msys_pid
WINPID=$winpid
PORT_PID=$port_pid
PORT=$biz_port
MGMT_PORT=$RESOLVED_MGMT_PORT
MGMT_HOST=$RESOLVED_MGMT_HOST
RPC_PORT=$rpc_port
PROFILE=$OPT_PROFILE
JAR_PATH=$jar_path
LOG_FILE=$OPT_LOG_DIR/cloud-${shell}.log
STARTED_AT=$started_at
EOF
}

cmd_build() {
  if ! is_source_repo; then
    log_err "当前目录非 ateng-solid-server 源码仓库，无法执行 Maven 打包 ($BASE_DIR)"
    exit 1
  fi
  if ! command -v mvn >/dev/null 2>&1; then
    log_err "未检测到 mvn 命令，无法执行构建"
    exit 1
  fi
  if [[ "${1:-}" != "--skip-toolchain-check" ]]; then
    check_toolchain
  fi

  local module_list=""
  local shells shell mod
  shells="$(resolve_ordered_shells forward)"
  while IFS= read -r shell; do
    [[ -n "$shell" ]] || continue
    mod="$(shell_module_path "$shell")"
    if [[ -n "$module_list" ]]; then
      module_list="${module_list},${mod}"
    else
      module_list="$mod"
    fi
  done <<< "$shells"

  local mvn_args=()
  if [[ "$OPT_CLEAN" == "true" ]]; then
    mvn_args+=("clean")
  fi
  mvn_args+=("package" "-pl" "$module_list" "-am" "-B" "-T" "1C")
  if [[ "$OPT_WITH_TESTS" == "false" ]]; then
    mvn_args+=("-DskipTests")
  fi

  log_info "正在构建微服务模块 (${module_list})..."
  (
    cd "$BASE_DIR" || exit 1
    mvn "${mvn_args[@]}"
  )

  local built_jar
  while IFS= read -r shell; do
    [[ -n "$shell" ]] || continue
    if built_jar="$(find_jar_for_shell "$shell")"; then
      log_ok "$(shell_app_name "$shell") Fat JAR 就绪: $built_jar"
    else
      log_err "Maven 构建完成，但未找到 $(shell_app_name "$shell")-*.jar"
      exit 1
    fi
  done <<< "$shells"
}

check_shell_port_status() {
  local shell="$1"
  local port="$2"
  local label="$3"
  local pids
  pids="$(get_port_pids "$port" || true)"
  if [[ -n "$pids" ]]; then
    if [[ -n "$STATE_PID" ]] && is_pid_alive "$STATE_PID" "$STATE_WINPID"; then
      log_ok "$(shell_app_name "$shell") ${label}端口 $port 由本脚本纳管实例监听中 (PID: $STATE_PID)"
    else
      log_warn "$(shell_app_name "$shell") ${label}端口 $port 已被外部进程占用 (PID: $(printf '%s' "$pids" | tr '\n' ' '))"
    fi
  else
    log_ok "$(shell_app_name "$shell") ${label}端口 $port 当前空闲可用"
  fi
}

cmd_check() {
  printf "\n%b=== ateng-solid-cloud 微服务环境与配置巡检 ===%b\n" "${C_BOLD}" "${C_RESET}"
  local failed=false

  if ! check_toolchain; then
    failed=true
  fi

  resolve_and_load_env

  if ! check_profile_config; then
    failed=true
  fi

  if ! check_nacos_reachable; then
    failed=true
  fi

  local shells shell biz_port rpc_port jar_path
  shells="$(resolve_ordered_shells forward)"
  while IFS= read -r shell; do
    [[ -n "$shell" ]] || continue
    biz_port="$(resolve_shell_port "$shell")"
    resolve_shell_mgmt_endpoint "$shell" "$biz_port"
    rpc_port="$(shell_rpc_port "$shell")"

    if jar_path="$(find_jar_for_shell "$shell")"; then
      log_ok "$(shell_app_name "$shell") Fat JAR 就绪: $jar_path"
    elif is_source_repo; then
      log_warn "暂未找到 $(shell_app_name "$shell") Fat JAR（首次 start 时将自动构建，或运行 bash scripts/cloud.sh build）"
    else
      log_err "未找到可执行 JAR: $(shell_app_name "$shell")-*.jar"
      failed=true
    fi

    read_shell_state "$shell"
    check_shell_port_status "$shell" "$biz_port" "业务"
    if [[ "$RESOLVED_MGMT_PORT" != "$biz_port" ]]; then
      check_shell_port_status "$shell" "$RESOLVED_MGMT_PORT" "管理"
    fi
    if [[ -n "$rpc_port" ]]; then
      check_shell_port_status "$shell" "$rpc_port" "Dubbo Triple"
    fi
  done <<< "$shells"

  if [[ "$failed" == "true" ]]; then
    exit 1
  fi
}

assert_no_port_conflict_for_shell() {
  local shell="$1"
  local biz_port="$2"
  local mgmt_port="$3"
  local rpc_port="$4"

  local existing
  existing="$(get_port_pids "$biz_port" || true)"
  if [[ -n "$existing" ]]; then
    log_err "$(shell_app_name "$shell") 业务端口 $biz_port 已被其他进程占用 (PID: $(printf '%s' "$existing" | tr '\n' ' '))，请先停止占用进程或调整环境变量"
    exit 1
  fi
  if [[ "$mgmt_port" != "$biz_port" ]]; then
    existing="$(get_port_pids "$mgmt_port" || true)"
    if [[ -n "$existing" ]]; then
      log_err "$(shell_app_name "$shell") 管理端口 $mgmt_port 已被其他进程占用 (PID: $(printf '%s' "$existing" | tr '\n' ' '))，请先停止占用进程或调整环境变量"
      exit 1
    fi
  fi
  if [[ -n "$rpc_port" ]]; then
    existing="$(get_port_pids "$rpc_port" || true)"
    if [[ -n "$existing" ]]; then
      log_err "$(shell_app_name "$shell") Dubbo Triple 端口 $rpc_port 已被其他进程占用 (PID: $(printf '%s' "$existing" | tr '\n' ' '))，请先停止占用进程或调整 SOLID_DUBBO_PORT"
      exit 1
    fi
  fi
}

start_single_shell() {
  local shell="$1"
  local app_name biz_port rpc_port
  app_name="$(shell_app_name "$shell")"
  biz_port="$(resolve_shell_port "$shell")"
  resolve_shell_mgmt_endpoint "$shell" "$biz_port"
  rpc_port="$(shell_rpc_port "$shell")"

  read_shell_state "$shell"
  if [[ -n "$STATE_PID" ]] && is_pid_alive "$STATE_PID" "$STATE_WINPID"; then
    local running_port="${STATE_PORT:-$biz_port}"
    if is_port_listening "$running_port"; then
      log_ok "$app_name 已在运行中 (PID: $STATE_PID | Profile: ${STATE_PROFILE:-unknown} | Port: $running_port)"
      return 0
    fi
  fi

  if [[ -f "$PID_FILE" || -f "$META_FILE" ]]; then
    clear_shell_state "$shell"
  fi

  assert_no_port_conflict_for_shell "$shell" "$biz_port" "$RESOLVED_MGMT_PORT" "$rpc_port"

  local jar_path=""
  if ! jar_path="$(find_jar_for_shell "$shell")"; then
    log_err "未找到可执行 JAR ($app_name)，请先执行 bash scripts/cloud.sh build 或使用 --jar 指定"
    exit 1
  fi

  mkdir -p "$OPT_LOG_DIR" "$OPT_PID_DIR"
  local console_log="$OPT_LOG_DIR/cloud-${shell}.log"
  local native_jar native_log_dir
  native_jar="$(to_native_path "$jar_path")"
  native_log_dir="$(to_native_path "$OPT_LOG_DIR")"

  if [[ -z "${SOLID_LOG_PATH:-}" ]]; then
    export SOLID_LOG_PATH="$native_log_dir"
  fi

  local jvm_args=(
    "-Dfile.encoding=UTF-8"
    "-Dsun.stdout.encoding=UTF-8"
    "-Dsun.stderr.encoding=UTF-8"
    "-Dstdout.encoding=UTF-8"
    "-Dstderr.encoding=UTF-8"
    "-XX:+ExitOnOutOfMemoryError"
  )
  if [[ "${#RESOLVED_JVM_OPTS_ARR[@]}" -gt 0 ]]; then
    jvm_args+=("${RESOLVED_JVM_OPTS_ARR[@]}")
  elif [[ "$OPT_PROFILE" == "prod" ]]; then
    jvm_args+=("-Xms512m" "-Xmx1024m")
  else
    jvm_args+=("-Xms256m" "-Xmx512m")
  fi

  local app_args=(
    "--spring.profiles.active=${OPT_PROFILE}"
    "--server.port=${biz_port}"
  )
  if [[ "$OPT_MGMT_PORT_SET" == "true" ]]; then
    app_args+=("--management.server.port=${OPT_MGMT_PORT}")
  fi
  if [[ "${#RESOLVED_APP_ARGS_ARR[@]}" -gt 0 ]]; then
    app_args+=("${RESOLVED_APP_ARGS_ARR[@]}")
  fi

  local extra_desc=""
  if [[ "$RESOLVED_MGMT_PORT" != "$biz_port" ]]; then
    extra_desc="${extra_desc} | MgmtPort: $RESOLVED_MGMT_PORT"
  fi
  if [[ -n "$rpc_port" ]]; then
    extra_desc="${extra_desc} | Triple: $rpc_port"
  fi
  log_info "正在启动 $app_name (Profile: $OPT_PROFILE | Port: $biz_port${extra_desc} | JAR: $(basename "$jar_path"))..."

  if [[ "$OPT_FG" == "true" ]]; then
    log_info "当前为前台模式，按 Ctrl+C 停止 $app_name"
    cd "$BASE_DIR" || exit 1
    exec java "${jvm_args[@]}" -jar "$native_jar" "${app_args[@]}"
  fi

  (
    cd "$BASE_DIR" || exit 1
    nohup java "${jvm_args[@]}" -jar "$native_jar" "${app_args[@]}" >> "$console_log" 2>&1 < /dev/null &
    printf '%s' "$!" > "$OPT_PID_DIR/.cloud-${shell}.spawn.pid"
  )

  local spawned_pid
  spawned_pid="$(cat "$OPT_PID_DIR/.cloud-${shell}.spawn.pid")"
  rm -f "$OPT_PID_DIR/.cloud-${shell}.spawn.pid"

  local winpid=""
  if is_windows; then
    winpid="$(get_winpid_for_msys_pid "$spawned_pid" || true)"
  fi
  write_shell_state "$shell" "$spawned_pid" "$winpid" "" "$biz_port" "$rpc_port" "$jar_path"

  local probe_url_host readiness_url elapsed=0 ready=false
  probe_url_host="$(format_url_host "$RESOLVED_MGMT_HOST")"
  readiness_url="http://${probe_url_host}:${RESOLVED_MGMT_PORT}/actuator/health/readiness"

  while [[ "$elapsed" -lt "$OPT_START_TIMEOUT" ]]; do
    if ! is_pid_alive "$spawned_pid" "$winpid"; then
      log_err "$app_name 启动过程中异常退出，最后 30 行控制台日志 ($console_log)："
      [[ -f "$console_log" ]] && tail -n 30 "$console_log" >&2 || true
      clear_shell_state "$shell"
      exit 1
    fi

    local ports_listening=false
    if is_port_listening "$biz_port"; then
      if [[ "$RESOLVED_MGMT_PORT" == "$biz_port" ]] || is_port_listening "$RESOLVED_MGMT_PORT"; then
        if [[ -z "$rpc_port" ]] || is_port_listening "$rpc_port"; then
          ports_listening=true
        fi
      fi
    fi

    if [[ "$ports_listening" == "true" ]]; then
      if command -v curl >/dev/null 2>&1; then
        if curl -sf -o /dev/null --max-time 2 "$readiness_url"; then
          ready=true
          break
        fi
      else
        ready=true
        break
      fi
    fi

    sleep 1
    elapsed=$((elapsed + 1))
  done

  if [[ "$ready" != "true" ]]; then
    log_err "等待 $app_name 端口 $biz_port (管理端口 $RESOLVED_MGMT_PORT) 就绪超时 (${OPT_START_TIMEOUT}s)，正在清理未就绪进程并回显末尾日志："
    stop_process_gracefully "$app_name" "$spawned_pid" "$winpid" "" 10
    clear_shell_state "$shell"
    [[ -f "$console_log" ]] && tail -n 30 "$console_log" >&2 || true
    exit 1
  fi

  local port_pid
  port_pid="$(get_port_pids "$biz_port" | head -n 1 || true)"
  write_shell_state "$shell" "$spawned_pid" "$winpid" "$port_pid" "$biz_port" "$rpc_port" "$jar_path"

  log_ok "$app_name 启动就绪 (Port: $biz_port${extra_desc} | PID: $spawned_pid)"
}

cmd_start() {
  check_toolchain
  resolve_and_load_env
  if [[ "$OPT_JVM_OPTS_SET" != "true" ]]; then
    OPT_JVM_OPTS="${JAVA_OPTS:-}"
  fi
  if [[ "$OPT_APP_ARGS_SET" != "true" ]]; then
    OPT_APP_ARGS="${SOLID_APP_ARGS:-}"
  fi
  validate_runtime_args

  if ! check_profile_config; then
    exit 1
  fi
  if ! check_nacos_reachable; then
    exit 1
  fi

  local shells shell need_build=false
  shells="$(resolve_ordered_shells forward)"
  if [[ "$OPT_BUILD" == "true" ]]; then
    need_build=true
  else
    while IFS= read -r shell; do
      [[ -n "$shell" ]] || continue
      if ! find_jar_for_shell "$shell" >/dev/null 2>&1; then
        if is_source_repo; then
          log_info "未检测到 $(shell_app_name "$shell") Fat JAR，触发统一构建..."
          need_build=true
          break
        else
          log_err "未找到可执行 JAR: $(shell_app_name "$shell")-*.jar"
          exit 1
        fi
      fi
    done <<< "$shells"
  fi

  if [[ "$need_build" == "true" ]]; then
    cmd_build --skip-toolchain-check
  fi

  while IFS= read -r shell; do
    [[ -n "$shell" ]] || continue
    start_single_shell "$shell"
  done <<< "$shells"

  log_ok "微服务启动流程全部完成！"
  printf "  - 网关入口: http://127.0.0.1:%s\n" "$(resolve_shell_port gateway)"
  printf "  - 运行环境: %s\n" "$OPT_PROFILE"
  printf "  - 状态与日志: bash scripts/cloud.sh status | bash scripts/cloud.sh logs -f\n"
}

stop_single_shell() {
  local shell="$1"
  local app_name default_port target_port
  app_name="$(shell_app_name "$shell")"
  default_port="$(resolve_shell_port "$shell")"
  read_shell_state "$shell"
  target_port="${STATE_PORT:-$default_port}"

  if [[ -n "$STATE_PID" ]] && is_pid_alive "$STATE_PID" "$STATE_WINPID"; then
    log_info "正在优雅停止 $app_name (PID: $STATE_PID | Port: $target_port | 等待上限: ${OPT_STOP_TIMEOUT}s)..."
    stop_process_gracefully "$app_name" "$STATE_PID" "$STATE_WINPID" "$STATE_PORT_PID" "$OPT_STOP_TIMEOUT"
    clear_shell_state "$shell"
    log_ok "$app_name 已停止"
    return 0
  fi

  clear_shell_state "$shell"

  local external_pids
  external_pids="$(get_port_pids "$target_port" || true)"
  if [[ -z "$external_pids" ]]; then
    log_info "$app_name 未运行（端口 $target_port 空闲）"
    return 0
  fi

  if [[ "$OPT_FORCE" != "true" ]]; then
    log_warn "未发现脚本纳管的 $app_name PID，但端口 $target_port 正被外部进程占用 (PID: $(printf '%s' "$external_pids" | tr '\n' ' '))；为避免误杀已跳过（强制清理请加 --force）"
    return 0
  fi

  log_warn "正在按 --force 强制清理 $app_name 端口 $target_port 上的外部进程: $(printf '%s' "$external_pids" | tr '\n' ' ')..."
  local p
  while IFS= read -r p; do
    [[ -n "$p" ]] || continue
    if is_windows; then
      kill_windows_pid_tree "$p" true
    else
      kill -TERM "$p" 2>/dev/null || true
    fi
  done <<< "$external_pids"

  if ! is_windows; then
    local i=0 remain_pids=""
    while [[ "$i" -lt 10 ]]; do
      remain_pids="$(get_port_pids "$target_port" || true)"
      [[ -z "$remain_pids" ]] && break
      sleep 1
      i=$((i + 1))
    done
    remain_pids="$(get_port_pids "$target_port" || true)"
    while IFS= read -r p; do
      [[ -n "$p" ]] || continue
      kill -KILL "$p" 2>/dev/null || true
    done <<< "$remain_pids"
  fi
  sleep 1

  if is_port_listening "$target_port"; then
    log_err "强制清理 $app_name 端口 $target_port 失败，请手动排查占用进程"
    exit 1
  fi
  log_ok "已强制释放 $app_name 端口 $target_port"
}

cmd_stop() {
  local shells shell
  shells="$(resolve_ordered_shells reverse)"
  while IFS= read -r shell; do
    [[ -n "$shell" ]] || continue
    stop_single_shell "$shell"
  done <<< "$shells"
}

cmd_restart() {
  cmd_stop
  cmd_start
}

status_single_shell() {
  local shell="$1"
  local app_name default_port
  app_name="$(shell_app_name "$shell")"
  default_port="$(resolve_shell_port "$shell")"
  read_shell_state "$shell"

  local target_port="${STATE_PORT:-$default_port}"
  local target_profile="${STATE_PROFILE:-$OPT_PROFILE}"
  local target_mgmt_port="${STATE_MGMT_PORT:-}"
  if [[ -z "$target_mgmt_port" ]]; then
    if [[ "$OPT_MGMT_PORT_SET" == "true" ]]; then
      target_mgmt_port="$OPT_MGMT_PORT"
    elif [[ "$target_profile" == "prod" ]]; then
      target_mgmt_port="$(shell_default_mgmt_port "$shell")"
    else
      target_mgmt_port="$target_port"
    fi
  fi
  local target_mgmt_host="${STATE_MGMT_HOST:-127.0.0.1}"
  local mgmt_url_host
  mgmt_url_host="$(format_url_host "$target_mgmt_host")"
  local rpc_port="${STATE_RPC_PORT:-}"
  if [[ -z "$rpc_port" ]]; then
    rpc_port="$(shell_rpc_port "$shell")"
  fi
  local port_pids
  port_pids="$(get_port_pids "$target_port" || true)"

  if [[ -n "$STATE_PID" ]] && is_pid_alive "$STATE_PID" "$STATE_WINPID"; then
    local listen_desc="端口监听中"
    if ! is_port_listening "$target_port"; then
      listen_desc="启动中/端口未就绪"
    elif [[ "$target_mgmt_port" != "$target_port" ]] && ! is_port_listening "$target_mgmt_port"; then
      listen_desc="启动中/管理端口未就绪"
    elif [[ -n "$rpc_port" ]] && ! is_port_listening "$rpc_port"; then
      listen_desc="启动中/Triple端口未就绪"
    fi

    local extra_tags=""
    [[ "$target_mgmt_port" != "$target_port" ]] && extra_tags="${extra_tags} | mgmt_port:${target_mgmt_port}"
    [[ -n "$rpc_port" ]] && extra_tags="${extra_tags} | triple:${rpc_port}"
    printf "%b[RUNNING]%b %s [profile:%s | port:%s%s | pid:%s%s | %s]\n" \
      "${C_GREEN}" "${C_RESET}" "$app_name" "$target_profile" "$target_port" "$extra_tags" \
      "$STATE_PID" "${STATE_WINPID:+ | winpid:$STATE_WINPID}" "$listen_desc"
    printf "          url: http://127.0.0.1:%s\n" "$target_port"
    printf "          actuator: http://%s:%s/actuator/health\n" "$mgmt_url_host" "$target_mgmt_port"
    printf "          log: %s\n" "$STATE_LOG"
    [[ -n "$STATE_STARTED_AT" ]] && printf "          started: %s\n" "$STATE_STARTED_AT"
    return 0
  fi

  if [[ -n "$port_pids" ]]; then
    printf "%b[EXTERNAL]%b %s 端口 %s 被非脚本进程占用 (PID: %s)\n" \
      "${C_YELLOW}" "${C_RESET}" "$app_name" "$target_port" "$(printf '%s' "$port_pids" | tr '\n' ' ')"
    return 0
  fi

  local rpc_desc=""
  [[ -n "$rpc_port" ]] && rpc_desc=" | Triple: $rpc_port"
  printf "%b[STOPPED]%b %s 未运行 (默认端口: %s%s)\n" \
    "${C_CYAN}" "${C_RESET}" "$app_name" "$target_port" "$rpc_desc"
}

cmd_status() {
  printf "\n%b=== ateng-solid-cloud 微服务状态 ===%b\n" "${C_BOLD}" "${C_RESET}"
  local shells shell
  shells="$(resolve_ordered_shells forward)"
  while IFS= read -r shell; do
    [[ -n "$shell" ]] || continue
    status_single_shell "$shell"
  done <<< "$shells"
}

resolve_log_file_for_shell() {
  local shell="$1"
  read_shell_state "$shell"
  if [[ "$OPT_ERROR_LOG" == "true" ]]; then
    printf '%s/ateng-solid-cloud-%s-error.log' "$OPT_LOG_DIR" "$shell"
  else
    printf '%s' "${STATE_LOG:-$OPT_LOG_DIR/cloud-${shell}.log}"
  fi
}

tail_stream_with_tag() {
  local tag="$1"
  local color="$2"
  local file="$3"
  local line
  while IFS= read -r line; do
    printf "%b[%s]%b %s\n" "$color" "$tag" "$C_RESET" "$line"
  done < <(tail -n "$OPT_LINES" -f "$file")
}

cmd_logs() {
  local shells shell target_log
  shells="$(resolve_ordered_shells forward)"

  if [[ "$TARGET" != "all" ]]; then
    target_log="$(resolve_log_file_for_shell "$TARGET")"
    if [[ ! -f "$target_log" ]]; then
      if [[ "$OPT_ERROR_LOG" == "true" ]]; then
        log_warn "未找到独立错误日志文件: $target_log（dev 模式不拆分子日志文件，请直接查看控制台日志 $OPT_LOG_DIR/cloud-${TARGET}.log）"
      else
        log_warn "日志文件尚不存在: $target_log"
      fi
      exit 1
    fi
    if [[ "$OPT_FOLLOW" == "true" ]]; then
      log_info "正在追踪日志 (Ctrl+C 退出): $target_log"
      tail -n "$OPT_LINES" -f "$target_log"
    else
      tail -n "$OPT_LINES" "$target_log"
    fi
    return 0
  fi

  local available_tags=()
  local available_files=()
  local available_colors=()
  while IFS= read -r shell; do
    [[ -n "$shell" ]] || continue
    target_log="$(resolve_log_file_for_shell "$shell")"
    if [[ -f "$target_log" ]]; then
      available_tags+=("cloud-${shell}")
      available_files+=("$target_log")
      available_colors+=("$(shell_color "$shell")")
    fi
  done <<< "$shells"

  if [[ "${#available_files[@]}" -eq 0 ]]; then
    log_warn "暂未找到任何微服务日志文件（期望路径: $OPT_LOG_DIR/cloud-{system,auth,gateway}.log）"
    exit 1
  fi

  if [[ "$OPT_FOLLOW" != "true" ]]; then
    local i
    for ((i = 0; i < ${#available_files[@]}; i++)); do
      printf "\n%b=== [%s] %s (last %s lines) ===%b\n" \
        "${C_BOLD}" "${available_tags[$i]}" "${available_files[$i]}" "$OPT_LINES" "${C_RESET}"
      tail -n "$OPT_LINES" "${available_files[$i]}"
    done
    return 0
  fi

  log_info "正在聚合追踪微服务日志 (Ctrl+C 退出)..."
  CLOUD_LOG_STREAM_PIDS=()
  CLOUD_LOG_STREAM_WINPIDS=()
  cleanup_cloud_log_streams() {
    local p wp
    if [[ "${#CLOUD_LOG_STREAM_WINPIDS[@]}" -gt 0 ]]; then
      for wp in "${CLOUD_LOG_STREAM_WINPIDS[@]}"; do
        [[ -n "$wp" ]] && kill_windows_pid_tree "$wp" true
      done
    fi
    if [[ "${#CLOUD_LOG_STREAM_PIDS[@]}" -gt 0 ]]; then
      for p in "${CLOUD_LOG_STREAM_PIDS[@]}"; do
        if ! is_windows && command -v pkill >/dev/null 2>&1; then
          pkill -TERM -P "$p" 2>/dev/null || true
        fi
        kill "$p" 2>/dev/null || true
      done
    fi
    CLOUD_LOG_STREAM_PIDS=()
    CLOUD_LOG_STREAM_WINPIDS=()
  }
  trap cleanup_cloud_log_streams INT TERM EXIT

  local i child_pid child_wp
  for ((i = 0; i < ${#available_files[@]}; i++)); do
    tail_stream_with_tag "${available_tags[$i]}" "${available_colors[$i]}" "${available_files[$i]}" &
    child_pid="$!"
    CLOUD_LOG_STREAM_PIDS+=("$child_pid")
    if is_windows; then
      child_wp="$(ps -W -p "$child_pid" 2>/dev/null | awk 'NR==2 {print $4}' || true)"
      [[ "$child_wp" =~ ^[0-9]+$ ]] && CLOUD_LOG_STREAM_WINPIDS+=("$child_wp")
    fi
  done
  wait
  cleanup_cloud_log_streams
  trap - INT TERM EXIT
}

parse_args() {
  local normalized_args=()
  local passthrough_seen=false
  while [[ "$#" -gt 0 ]]; do
    if [[ "$passthrough_seen" == "true" ]]; then
      normalized_args+=("$1")
      shift
      continue
    fi
    case "$1" in
      --)
        passthrough_seen=true
        normalized_args+=("--")
        shift
        ;;
      -p=*|--profile=*|--port=*|--mgmt-port=*|--env-file=*|--jar=*|--jvm-opts=*|--app-args=*|--log-dir=*|--pid-dir=*|--timeout=*|--stop-timeout=*|-n=*|--lines=*)
        normalized_args+=("${1%%=*}" "${1#*=}")
        shift
        ;;
      *)
        normalized_args+=("$1")
        shift
        ;;
    esac
  done

  if [[ "${#normalized_args[@]}" -gt 0 ]]; then
    set -- "${normalized_args[@]}"
  else
    set --
  fi

  while [[ "$#" -gt 0 ]]; do
    case "$1" in
      --)
        shift
        while [[ "$#" -gt 0 ]]; do
          EXTRA_APP_ARGS+=("$1")
          shift
        done
        break
        ;;
      start|stop|restart|status|logs|build|check|help)
        if [[ -z "$ACTION" ]]; then
          ACTION="$1"
          shift
        else
          log_err "重复或位置错误的子命令: $1"
          exit 1
        fi
        ;;
      all|system|auth|gateway)
        if [[ -z "$TARGET" ]]; then
          TARGET="$1"
          shift
        else
          log_err "重复指定的目标参数: $1"
          exit 1
        fi
        ;;
      -p|--profile)
        [[ "$#" -ge 2 ]] || { log_err "$1 缺少参数"; exit 1; }
        OPT_PROFILE="$2"
        [[ -n "$OPT_PROFILE" ]] || { log_err "--profile 缺少参数"; exit 1; }
        shift 2
        ;;
      --port)
        [[ "$#" -ge 2 ]] || { log_err "--port 缺少参数"; exit 1; }
        OPT_PORT="$2"
        is_positive_int "$OPT_PORT" || { log_err "--port 必须为正整数: $OPT_PORT"; exit 1; }
        OPT_PORT_SET=true
        shift 2
        ;;
      --mgmt-port)
        [[ "$#" -ge 2 ]] || { log_err "--mgmt-port 缺少参数"; exit 1; }
        OPT_MGMT_PORT="$2"
        is_positive_int "$OPT_MGMT_PORT" || { log_err "--mgmt-port 必须为正整数: $OPT_MGMT_PORT"; exit 1; }
        OPT_MGMT_PORT_SET=true
        shift 2
        ;;
      --env-file)
        [[ "$#" -ge 2 ]] || { log_err "--env-file 缺少路径参数"; exit 1; }
        OPT_ENV_FILE="$2"
        [[ -n "$OPT_ENV_FILE" ]] || { log_err "--env-file 缺少路径参数"; exit 1; }
        shift 2
        ;;
      --jar)
        [[ "$#" -ge 2 ]] || { log_err "--jar 缺少路径参数"; exit 1; }
        OPT_JAR="$2"
        [[ -n "$OPT_JAR" ]] || { log_err "--jar 缺少路径参数"; exit 1; }
        OPT_JAR_SET=true
        shift 2
        ;;
      --jvm-opts)
        [[ "$#" -ge 2 ]] || { log_err "--jvm-opts 缺少参数值"; exit 1; }
        OPT_JVM_OPTS="$2"
        OPT_JVM_OPTS_SET=true
        shift 2
        ;;
      --app-args)
        [[ "$#" -ge 2 ]] || { log_err "--app-args 缺少参数值"; exit 1; }
        OPT_APP_ARGS="$2"
        OPT_APP_ARGS_SET=true
        shift 2
        ;;
      --log-dir)
        [[ "$#" -ge 2 ]] || { log_err "--log-dir 缺少路径参数"; exit 1; }
        OPT_LOG_DIR="$2"
        [[ -n "$OPT_LOG_DIR" ]] || { log_err "--log-dir 缺少路径参数"; exit 1; }
        shift 2
        ;;
      --pid-dir)
        [[ "$#" -ge 2 ]] || { log_err "--pid-dir 缺少路径参数"; exit 1; }
        OPT_PID_DIR="$2"
        [[ -n "$OPT_PID_DIR" ]] || { log_err "--pid-dir 缺少路径参数"; exit 1; }
        shift 2
        ;;
      --build)
        OPT_BUILD=true
        shift
        ;;
      --clean)
        OPT_CLEAN=true
        shift
        ;;
      --with-tests)
        OPT_WITH_TESTS=true
        shift
        ;;
      --fg)
        OPT_FG=true
        shift
        ;;
      --force)
        OPT_FORCE=true
        shift
        ;;
      --skip-env-check)
        OPT_SKIP_ENV_CHECK=true
        shift
        ;;
      --timeout)
        [[ "$#" -ge 2 ]] || { log_err "--timeout 缺少参数"; exit 1; }
        OPT_START_TIMEOUT="$2"
        is_positive_int "$OPT_START_TIMEOUT" || { log_err "--timeout 必须为正整数: $OPT_START_TIMEOUT"; exit 1; }
        shift 2
        ;;
      --stop-timeout)
        [[ "$#" -ge 2 ]] || { log_err "--stop-timeout 缺少参数"; exit 1; }
        OPT_STOP_TIMEOUT="$2"
        is_positive_int "$OPT_STOP_TIMEOUT" || { log_err "--stop-timeout 必须为正整数: $OPT_STOP_TIMEOUT"; exit 1; }
        shift 2
        ;;
      -f|--follow)
        OPT_FOLLOW=true
        shift
        ;;
      -n|--lines)
        [[ "$#" -ge 2 ]] || { log_err "$1 缺少参数"; exit 1; }
        OPT_LINES="$2"
        is_positive_int "$OPT_LINES" || { log_err "--lines 必须为正整数: $OPT_LINES"; exit 1; }
        shift 2
        ;;
      --error)
        OPT_ERROR_LOG=true
        shift
        ;;
      -h|--help)
        ACTION="help"
        shift
        ;;
      *)
        log_err "未知参数: $1"
        show_help
        exit 1
        ;;
    esac
  done

  if [[ -z "$ACTION" ]]; then
    ACTION="help"
  fi
  if [[ -z "$TARGET" ]]; then
    TARGET="all"
  fi
}

parse_args "$@"
validate_runtime_args

case "$ACTION" in
  start) cmd_start ;;
  stop) cmd_stop ;;
  restart) cmd_restart ;;
  status) cmd_status ;;
  logs) cmd_logs ;;
  build) cmd_build ;;
  check) cmd_check ;;
  help) show_help ;;
esac
