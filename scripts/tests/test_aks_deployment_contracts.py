from __future__ import annotations

import pathlib
import re
import subprocess

import yaml


ROOT = pathlib.Path(__file__).resolve().parents[2]


def render_overlay(name: str) -> list[dict]:
    result = subprocess.run(
        ["kubectl", "kustomize", str(ROOT / "k8s" / "aks" / "overlays" / name)],
        check=True,
        capture_output=True,
        text=True,
    )
    return [document for document in yaml.safe_load_all(result.stdout) if document]


def main() -> None:
    readiness_probe_timeout = None
    for overlay in ("original", "recovery"):
        resources = render_overlay(overlay)
        deployments = [
            resource
            for resource in resources
            if resource.get("kind") == "Deployment"
            and resource["metadata"]["name"] == "orders-api"
        ]
        assert len(deployments) == 1, f"{overlay}: expected one orders-api Deployment"
        containers = [
            container
            for container in deployments[0]["spec"]["template"]["spec"]["containers"]
            if container["name"] == "orders-api"
        ]
        assert len(containers) == 1, f"{overlay}: expected one orders-api container"
        container = containers[0]

        expected = {
            "startupProbe": ("/actuator/health/liveness", 2, 30),
            "livenessProbe": ("/actuator/health/liveness", 2, 3),
            "readinessProbe": ("/actuator/health/readiness", 10, 3),
        }
        for probe_name, (path, timeout, threshold) in expected.items():
            probe = container[probe_name]
            assert probe["exec"]["command"] == [
                "wget",
                "-qO-",
                f"http://127.0.0.1:8080{path}",
            ], f"{overlay}: {probe_name} must use the container-local actuator endpoint"
            assert probe["timeoutSeconds"] == timeout
            assert probe["failureThreshold"] == threshold
            if probe_name == "readinessProbe":
                readiness_probe_timeout = probe["timeoutSeconds"]

    timeout_script = (ROOT / "scripts" / "AksHealthTimeouts.ps1").read_text(
        encoding="utf-8"
    )

    def setting(name: str) -> int:
        match = re.search(rf"^\${name}\s*=\s*(\d+)\s*$", timeout_script, re.MULTILINE)
        assert match, f"missing numeric ${name} setting"
        return int(match.group(1))

    request_timeout = setting("AksReadinessRequestTimeoutSeconds")
    attempts = setting("AksReadinessPollAttempts")
    delay_ms = setting("AksReadinessPollDelayMilliseconds")
    assert readiness_probe_timeout is not None
    assert request_timeout >= readiness_probe_timeout
    assert attempts > 0
    assert attempts * (request_timeout + delay_ms / 1000) <= 300

    deploy_script = (ROOT / "scripts" / "Deploy-AksWorkloads.ps1").read_text(
        encoding="utf-8"
    )
    credentials = deploy_script.index("'aks', 'get-credentials'")
    conversion = deploy_script.index(
        "'convert-kubeconfig', '--login', 'azurecli', '--kubeconfig', $Kubeconfig"
    )
    verification = deploy_script.index(
        "'--kubeconfig', $Kubeconfig, 'get', '--raw=/version'"
    )
    assert credentials < conversion < verification
    for script in (deploy_script, (ROOT / "scripts" / "Invoke-AksE2E.ps1").read_text()):
        assert "-TimeoutSec $AksReadinessRequestTimeoutSeconds" in script
        assert "$AksReadinessPollAttempts" in script
        assert "$AksReadinessPollDelayMilliseconds" in script

    prerequisite_script = (
        ROOT / "scripts" / "Test-AksPrerequisites.ps1"
    ).read_text(encoding="utf-8")
    assert "'kubelogin'" in prerequisite_script

    print("AKS deployment contracts passed.")


if __name__ == "__main__":
    main()
