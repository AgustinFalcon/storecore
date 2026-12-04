#!/usr/bin/env sh
# Sourced by offline wrappers. Inspect only the manifest main section, unfold
# continuation lines, and never print values supplied by the artifact.
verify_offline_artifact() {
  offline_manifest=$("${STORECORE_UNZIP_BIN:-unzip}" -p "$1" META-INF/MANIFEST.MF 2>/dev/null) || return 1
  printf '%s\n' "$offline_manifest" | LC_ALL=C awk -v expected="$2" '
    function record(    colon, name, value) {
      if (pending == "") return
      colon = index(pending, ": ")
      if (colon == 0) { invalid = 1; pending = ""; return }
      name = tolower(substr(pending, 1, colon - 1))
      value = substr(pending, colon + 2)
      if (name == "main-class") { mains++; main = value }
      if (name == "start-class") { starts++; start = value }
      pending = ""
    }
    {
      sub(/\r$/, "")
      if ($0 == "") { record(); finished = 1; exit }
      if (substr($0, 1, 1) == " ") {
        if (pending == "") invalid = 1
        pending = pending substr($0, 2)
      } else { record(); pending = $0 }
    }
    END {
      if (!finished) record()
      if (invalid || mains != 1 || starts != 1 ||
          main != "org.springframework.boot.loader.launch.JarLauncher" || start != expected) exit 1
    }
  '
}
