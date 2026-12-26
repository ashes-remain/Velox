#!/bin/bash
export DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1
cd "$(git -C "$(dirname "$0")" rev-parse --show-toplevel)/windows/Velox"
/opt/tools/dotnet/dotnet build Velox.csproj -c Release -p:EnableWindowsTargeting=true -v q -clp:ErrorsOnly 2>&1 | sort -u | sed "s#$PWD/##" | cut -c1-260 | head -40
echo "windows exit ${PIPESTATUS[0]}"
