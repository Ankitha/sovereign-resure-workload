"""Offline safety checks for the opt-in demo; never contacts a Kubernetes API."""
from pathlib import Path
import subprocess
import yaml

ROOT = Path(__file__).resolve().parents[2]
EXPECTED = {
    "orders-api", "postgres", "local-registry", "prometheus",
    "sovereign-rescue-ui", "sovereign-rescue-api",
}


def render(path):
    result = subprocess.run(
        ["kubectl", "kustomize", str(ROOT / path)],
        check=True, capture_output=True, text=True,
    )
    return list(yaml.safe_load_all(result.stdout))


for variant in ("k8s/platform-demo", "k8s/platform-demo/live"):
    objects = render(variant)
    assert all(o["kind"] != "Secret" for o in objects), "Never check in demo credentials"
    assert all(o["kind"] not in ("ClusterRole", "ClusterRoleBinding", "Ingress") for o in objects)
    for obj in objects:
        if obj["kind"] != "Namespace":
            assert obj["metadata"]["namespace"] == "sovereign-demo"
    deployments = {o["metadata"]["name"]: o for o in objects if o["kind"] == "Deployment"}
    services = {o["metadata"]["name"]: o for o in objects if o["kind"] == "Service"}
    assert set(deployments) == set(services) == EXPECTED
    for name, service in services.items():
        assert service["spec"].get("type", "ClusterIP") == "ClusterIP"
        pod = deployments[name]["spec"]["template"]
        assert all(pod["metadata"]["labels"].get(k) == v
                   for k, v in service["spec"]["selector"].items())
        spec = pod["spec"]
        assert not spec.get("hostNetwork") and not spec.get("hostPID")
        assert spec["securityContext"]["runAsNonRoot"]
        for container in spec["containers"]:
            assert "resources" in container
            assert not container["securityContext"].get("allowPrivilegeEscalation", True)
            assert not any("hostPort" in p for p in container.get("ports", []))
    api = deployments["sovereign-rescue-api"]["spec"]["template"]["spec"]
    env = {e["name"]: e["value"] for e in api["containers"][0]["env"]}
    live = variant.endswith("/live")
    assert api["automountServiceAccountToken"] is live
    assert env["RESCUE_LIVE_ENABLED"] == str(live).lower()
    assert env["RESCUE_CLUSTER_READ_ENABLED"] == str(live).lower()
    assert env["SERVER_PORT"] == "8090"
    annotation = deployments["orders-api"]["metadata"].get("annotations", {})
    assert (annotation.get("sovereign-rescue.io/allow-disruption") == "true") is live
    for role in (o for o in objects if o["kind"] == "Role"):
        for rule in role["rules"]:
            assert "secrets" not in rule["resources"]
            assert "*" not in rule["resources"] + rule["verbs"] + rule["apiGroups"]
            if set(rule["verbs"]) - {"get", "list"}:
                assert rule["verbs"] == ["patch"]
                assert rule["resources"] == ["deployments"]
                assert rule["resourceNames"] == ["orders-api"]
    print(f"PASS {variant}: {len(objects)} resources, six private services, safe defaults/RBAC")
