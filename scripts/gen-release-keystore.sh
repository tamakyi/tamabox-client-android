#!/usr/bin/env bash
# 生成 Android Release 签名 keystore，并输出配置 GitHub Actions 所需的 4 个 secrets 值
# 以及 Android App Links 需要的 SHA-256 证书指纹。
#
# 用法（在仓库根目录执行，Git Bash / Linux / macOS 均可）：
#   # 1) 全新生成（交互式输入密码，推荐）
#   ./scripts/gen-release-keystore.sh
#
#   # 2) 已有 keystore，只导出 secrets 与指纹
#   ./scripts/gen-release-keystore.sh ./release-keystore/tamabox-release.jks
#
#   # 3) 非交互式（CI/自动化；密码通过环境变量传入，注意不要写进脚本）
#   KEYSTORE_PASSWORD='...' KEY_PASSWORD='...' KEY_ALIAS='tamabox' \
#     ./scripts/gen-release-keystore.sh ./release-keystore/tamabox-release.jks
#
# 可选环境变量：
#   KEYTOOL              keytool 可执行文件路径（找不到时手动指定）
#   JAVA_HOME            JDK 根目录（会尝试 $JAVA_HOME/bin/keytool）
#                        WSL 里没装 Java 时，脚本会自动探测 /mnt/c 下的常见 Windows JDK
#   KEYSTORE_PASSWORD    keystore 库密码（不设则交互式提示）
#   KEY_PASSWORD         密钥密码（不设则与库密码相同）
#   KEY_ALIAS            密钥别名（默认 tamabox）
#   KEY_VALIDITY         有效期天数（默认 10000）
#   KEY_ALG              签名算法：RSA（默认）或 EC
#   KEY_SIZE             RSA 密钥位数（默认 4096；平台也支持 8192/16384，但工具链兼容性与签名速度折中考虑 4096）
#   KEY_CURVE            EC 曲线（默认 secp256r1，即 NIST P-256；可选 secp384r1 / secp521r1）
#
# 安全提示：
#   - 生成的 .jks 与 keystore.properties 已被 .gitignore 排除，不会进仓库。
#   - 请把 keystore 离线备份一份；签名证书一旦发布就绝不能更换。
#   - 本脚本只在本机生成，不上传任何内容，也不会读取 GitHub/Gitea token。

set -euo pipefail

usage() {
  sed -n '2,28p' "$0" | sed 's/^# \{0,1\}//'
  exit 0
}

if [[ "${1:-}" == "-h" || "${1:-}" == "--help" ]]; then
  usage
fi

FORCE=0
if [[ "${1:-}" == "--force" ]]; then
  FORCE=1
  shift
fi

OUT="${1:-./release-keystore/tamabox-release.jks}"
mkdir -p "$(dirname "$OUT")"

# ── 定位 keytool ────────────────────────────────────────────────────
KEYTOOL="${KEYTOOL:-}"
if [[ -z "$KEYTOOL" ]]; then
  if command -v keytool >/dev/null 2>&1; then
    KEYTOOL="$(command -v keytool)"
  elif [[ -n "${JAVA_HOME:-}" ]]; then
    JH="${JAVA_HOME//\\//}"                       # Windows 反斜杠转斜杠
    if [[ "$JH" =~ ^[A-Za-z]: ]]; then
      JH="/${JH:0:1}${JH:2}"                     # C:/... -> /C/...，Git Bash 可接受
    fi
    KEYTOOL="$JH/bin/keytool"
  fi
fi
if [[ -z "$KEYTOOL" || ! -x "$KEYTOOL" ]]; then
  # WSL 里通常没装 Linux 版 Java，但能直接执行 Windows 的 keytool.exe。
  # 探测 /mnt/c 下常见 JDK 安装位置（只取匹配到的第一个）。
  for candidate in \
    /mnt/c/Program\ Files/Java/*/bin/keytool.exe \
    /mnt/c/Program\ Files/Eclipse\ Adoptium/*/bin/keytool.exe \
    /mnt/c/OtherFiles/jdk-*/bin/keytool.exe \
    /mnt/c/Users/*/scoop/apps/*/current/bin/keytool.exe; do
    if [[ -x "$candidate" ]]; then
      KEYTOOL="$candidate"
      break
    fi
  done
fi
if [[ -z "$KEYTOOL" || ! -x "$KEYTOOL" ]]; then
  echo "错误：找不到 keytool。请设置 JAVA_HOME，或用 KEYTOOL=/path/to/keytool 指定。" >&2
  exit 1
fi
echo "keytool: $KEYTOOL"

# Windows 版 keytool.exe 在 WSL 里不能直接吃 POSIX 路径（/tmp/x 会被当成 \tmp\x），
# 需要用 wslpath -w 转成 UNC/Windows 路径。检测依据：路径以 /mnt/ 开头或后缀 .exe。
KEYTOOL_ARG="$OUT"
if [[ "$KEYTOOL" == *.exe ]] && command -v wslpath >/dev/null 2>&1; then
  WIN_DIR="$(wslpath -w "$(dirname "$OUT")" 2>/dev/null || true)"
  WIN_BASE="$(basename "$OUT")"
  if [[ -n "$WIN_DIR" ]]; then
    KEYTOOL_ARG="$WIN_DIR\\$WIN_BASE"
  fi
fi

# ── 读取密码 ────────────────────────────────────────────────────────
ALIAS="${KEY_ALIAS:-tamabox}"
VALIDITY="${KEY_VALIDITY:-10000}"
ALG="$(echo "${KEY_ALG:-RSA}" | tr '[:lower:]' '[:upper:]')"
SIZE="${KEY_SIZE:-4096}"
CURVE="${KEY_CURVE:-secp256r1}"

read_secret() {
  local prompt="$1" var="$2" value
  if [[ -n "${!var:-}" ]]; then
    return
  fi
  if [[ -t 0 ]]; then
    read -r -s -p "$prompt" value
    echo
  else
    read -r value
  fi
  printf -v "$var" '%s' "$value"
}

if [[ ! -f "$OUT" || "$FORCE" == 1 ]]; then
  read_secret "keystore 库密码: " KEYSTORE_PASSWORD
  if [[ ${#KEYSTORE_PASSWORD} -lt 6 ]]; then
    echo "错误：库密码至少 6 位。" >&2
    exit 1
  fi
  read_secret "密钥密码（直接回车则与库密码相同）: " KEY_PASSWORD
  KEY_PASSWORD="${KEY_PASSWORD:-$KEYSTORE_PASSWORD}"
  if [[ -f "$OUT" ]]; then
    echo "警告：将覆盖已有 keystore：$OUT" >&2
  fi
  if [[ "$ALG" == "EC" ]]; then
    echo "正在生成 keystore（EC $CURVE，有效期 $VALIDITY 天）..."
    KEY_ARGS=(-keyalg EC -groupname "$CURVE")
  else
    echo "正在生成 keystore（RSA $SIZE，有效期 $VALIDITY 天）..."
    KEY_ARGS=(-keyalg RSA -keysize "$SIZE")
  fi
  "$KEYTOOL" -genkeypair \
    -keystore "$KEYTOOL_ARG" \
    -alias "$ALIAS" \
    "${KEY_ARGS[@]}" \
    -validity "$VALIDITY" \
    -storepass "$KEYSTORE_PASSWORD" \
    -keypass "$KEY_PASSWORD" \
    -dname "CN=TamaBox Android Release, OU=TamaBox, O=TamaBox, L=Beijing, ST=Beijing, C=CN" \
    -noprompt
else
  echo "检测到已有 keystore，跳过生成：$OUT"
  echo "（如需强制重新生成，加 --force；注意换签名会导致老用户无法升级）"
  if [[ -z "${KEYSTORE_PASSWORD:-}" ]]; then
    read_secret "keystore 库密码: " KEYSTORE_PASSWORD
  fi
  if [[ -z "${KEY_PASSWORD:-}" ]]; then
    read_secret "密钥密码（直接回车则与库密码相同）: " KEY_PASSWORD
    KEY_PASSWORD="${KEY_PASSWORD:-$KEYSTORE_PASSWORD}"
  fi
fi

# ── 导出 Base64 与指纹 ─────────────────────────────────────────────
B64="$(base64 "$OUT" | tr -d '\r\n')"

RAW_FP="$("$KEYTOOL" -list -v -keystore "$KEYTOOL_ARG" -storepass "$KEYSTORE_PASSWORD" -alias "$ALIAS" 2>/dev/null \
  | grep -i 'SHA256:' | head -1 | sed 's/.*SHA256:[[:space:]]*//' | tr -d '\r')"
if [[ -z "$RAW_FP" ]]; then
  echo "错误：无法从 keystore 读取 SHA-256 指纹（别名 $ALIAS 是否正确？）。" >&2
  exit 1
fi
FP_PLAIN="$(echo "$RAW_FP" | tr -d ' :')"
FP_COLON="$(echo "$RAW_FP" | sed 's/[[:space:]]//g')"

echo
echo "==================== GitHub Actions Secrets ===================="
echo "在 GitHub 仓库 → Settings → Secrets and variables → Actions → New repository secret 中逐项添加："
echo
echo "ANDROID_KEYSTORE_BASE64 ="
echo "$B64"
echo
echo "ANDROID_KEYSTORE_PASSWORD = $KEYSTORE_PASSWORD"
echo "ANDROID_KEY_ALIAS = $ALIAS"
echo "ANDROID_KEY_PASSWORD = $KEY_PASSWORD"
echo
echo "==================== Android App Links 指纹 ===================="
echo "服务端 conf/app.ini 的 [client] android_cert_fingerprints 填下面任意一个："
echo "  带冒号: $FP_COLON"
echo "  无冒号: $FP_PLAIN"
echo
echo "==================== 安全检查 ===================="
echo "keystore: $OUT"
echo "请确认：$OUT 与 keystore.properties 均未被 git 跟踪："
git check-ignore -v "$OUT" 2>/dev/null || echo "警告：$OUT 未被 .gitignore 排除，请不要提交！"
echo
echo "请把 keystore 离线备份一份。发布后更换签名会导致已安装用户无法升级。"
