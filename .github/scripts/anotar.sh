#!/usr/bin/env bash
# Publica las líneas recibidas por stdin como anotaciones de GitHub Actions.
# Uso: <comando> | anotar <notice|warning|error> <título> <máx_líneas>
# Cada línea se recorta a 300 caracteres y se escapa '%' para el comando de workflow.
anotar() {
  local nivel="$1" titulo="$2" max="$3" n=0 linea
  while [ "$n" -lt "$max" ] && IFS= read -r linea; do
    linea="${linea%$'\r'}"
    if [ -z "${linea//[[:space:]]/}" ]; then
      continue
    fi
    linea="${linea:0:300}"
    linea="${linea//'%'/'%25'}"
    echo "::${nivel} title=${titulo}::${linea}"
    n=$((n + 1))
  done
}
