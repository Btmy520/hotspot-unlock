#!/usr/bin/env bash
# Shared Android SDK / Gradle dependency resolver for host scripts and legacy build.sh.
# Keeps third-party Google Android SDK binaries out of Git while resolving them cleanly
# from ANDROID_HOME, ANDROID_SDK_ROOT, local.properties, or local untracked tools/.

resolve_android_sdk_dir() {
    local project_dir="$1"
    local candidate=""
    for candidate in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}"; do
        if [ -n "$candidate" ] && [ -d "$candidate" ]; then
            printf '%s\n' "$candidate"
            return 0
        fi
    done

    local local_props="$project_dir/local.properties"
    if [ -f "$local_props" ]; then
        local sdk_line
        sdk_line="$(grep -E '^[[:space:]]*sdk\.dir=' "$local_props" | tail -n 1 || true)"
        if [ -n "$sdk_line" ]; then
            candidate="${sdk_line#*=}"
            candidate="${candidate%$'\r'}"
            candidate="${candidate//\\:/:}"
            candidate="${candidate//\\\\/\\}"
            if [ -d "$candidate" ]; then
                printf '%s\n' "$candidate"
                return 0
            fi
        fi
    fi

    for candidate in "${HOME:-}/Android/Sdk" "/opt/android-sdk" "/usr/lib/android-sdk"; do
        if [ -n "$candidate" ] && [ -d "$candidate" ]; then
            printf '%s\n' "$candidate"
            return 0
        fi
    done
    return 1
}

_newest_glob_match() {
    local best=""
    if [ "$#" -eq 0 ]; then
        return 1
    fi
    best="$(printf '%s\n' "$@" | sort -V | tail -n 1)"
    if [ -n "$best" ] && [ -e "$best" ]; then
        printf '%s\n' "$best"
        return 0
    fi
    return 1
}

resolve_android_jar() {
    local project_dir="$1"
    if [ -n "${ANDROID_JAR:-}" ] && [ -f "$ANDROID_JAR" ]; then
        printf '%s\n' "$ANDROID_JAR"
        return 0
    fi

    local sdk_dir=""
    sdk_dir="$(resolve_android_sdk_dir "$project_dir" || true)"
    if [ -n "$sdk_dir" ] && [ -d "$sdk_dir/platforms" ]; then
        local matches=()
        local f
        for f in "$sdk_dir"/platforms/android-*/android.jar; do
            [ -f "$f" ] && matches+=("$f")
        done
        if [ "${#matches[@]}" -gt 0 ]; then
            _newest_glob_match "${matches[@]}"
            return 0
        fi
    fi

    if [ -f "$project_dir/tools/android.jar" ]; then
        printf '%s\n' "$project_dir/tools/android.jar"
        return 0
    fi

    echo "Error: android.jar not found. Set ANDROID_HOME / ANDROID_SDK_ROOT / ANDROID_JAR or configure sdk.dir in local.properties." >&2
    return 1
}

resolve_sdk_build_tool() {
    local project_dir="$1"
    local tool_rel="$2"
    local fallback_local="${3:-}"
    local sdk_dir=""
    sdk_dir="$(resolve_android_sdk_dir "$project_dir" || true)"
    if [ -n "$sdk_dir" ] && [ -d "$sdk_dir/build-tools" ]; then
        local matches=()
        local f
        for f in "$sdk_dir"/build-tools/*/"$tool_rel"; do
            [ -e "$f" ] && matches+=("$f")
        done
        if [ "${#matches[@]}" -gt 0 ]; then
            _newest_glob_match "${matches[@]}"
            return 0
        fi
    fi

    if [ -n "$fallback_local" ] && [ -e "$fallback_local" ]; then
        printf '%s\n' "$fallback_local"
        return 0
    fi

    local base_name
    base_name="$(basename "$tool_rel")"
    if command -v "$base_name" >/dev/null 2>&1; then
        command -v "$base_name"
        return 0
    fi
    return 1
}

resolve_aapt2() {
    local project_dir="$1"
    if [ -n "${AAPT2_BIN:-}" ] && [ -x "$AAPT2_BIN" ]; then
        printf '%s\n' "$AAPT2_BIN"
        return 0
    fi
    resolve_sdk_build_tool "$project_dir" "aapt2" "$project_dir/tools/aapt2" || {
        echo "Error: aapt2 not found. Install Android SDK build-tools and set ANDROID_HOME or AAPT2_BIN." >&2
        return 1
    }
}

resolve_d8_jar() {
    local project_dir="$1"
    if [ -n "${D8_JAR:-}" ] && [ -f "$D8_JAR" ]; then
        printf '%s\n' "$D8_JAR"
        return 0
    fi
    resolve_sdk_build_tool "$project_dir" "lib/d8.jar" "$project_dir/tools/r8.jar" || {
        echo "Error: d8.jar / r8.jar not found. Install Android SDK build-tools and set ANDROID_HOME or D8_JAR." >&2
        return 1
    }
}

resolve_shizuku_jars() {
    local project_dir="$1"
    local out_dir="$2"
    mkdir -p "$out_dir"
    local gradle_home="${GRADLE_USER_HOME:-${HOME:-}/.gradle}"
    local mod jar_path aar_path
    local resolved=()
    for mod in api provider aidl shared; do
        jar_path="$project_dir/tools/shizuku-${mod}/classes.jar"
        if [ -f "$jar_path" ]; then
            resolved+=("$jar_path")
            continue
        fi
        aar_path=""
        if [ -d "$gradle_home/caches/modules-2/files-2.1/dev.rikka.shizuku/$mod" ]; then
            local aars=()
            local f
            for f in "$gradle_home"/caches/modules-2/files-2.1/dev.rikka.shizuku/"$mod"/*/*/*.aar; do
                [ -f "$f" ] && aars+=("$f")
            done
            if [ "${#aars[@]}" -gt 0 ]; then
                aar_path="$(_newest_glob_match "${aars[@]}")"
            fi
        fi
        if [ -n "$aar_path" ]; then
            unzip -p "$aar_path" classes.jar > "$out_dir/shizuku-${mod}.jar"
            resolved+=("$out_dir/shizuku-${mod}.jar")
            continue
        fi
        echo "Error: Shizuku '$mod' classes.jar not found. Run './gradlew :app:assembleRelease' once to populate Gradle cache, or place jars in tools/shizuku-$mod/." >&2
        return 1
    done
    printf '%s\n' "${resolved[@]}"
}
