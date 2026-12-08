#!/usr/bin/env bash
# Deja en GitHub solo las 3 últimas versiones que sirven. Las anteriores a la v1.0.39 se borran
# siempre: su botón de actualizar cerraba la app. Se borra también su etiqueta; el código no se toca.
# Con SIMULAR=1 solo dice qué haría.
set -euo pipefail
MINIMA=39
GUARDAR=3
guardadas=0
gh release list --limit 200 --exclude-drafts --json tagName,createdAt \
  --jq 'sort_by(.createdAt) | reverse | .[].tagName' > "${RUNNER_TEMP:-/tmp}/versiones.txt"
while read -r tag; do
  if [[ ! "$tag" =~ ^v1\.0\.([0-9]+)$ ]]; then
    echo "No es una versión de la app, se deja: $tag"
    continue
  fi
  if (( BASH_REMATCH[1] >= MINIMA && guardadas < GUARDAR )); then
    guardadas=$((guardadas + 1))
    echo "Se queda $tag"
    continue
  fi
  echo "Borrando $tag"
  [[ "${SIMULAR:-0}" == 1 ]] || gh release delete "$tag" --yes --cleanup-tag
done < "${RUNNER_TEMP:-/tmp}/versiones.txt"
