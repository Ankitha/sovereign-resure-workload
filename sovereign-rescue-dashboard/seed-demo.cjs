// Drives the platform API through the whole assurance flow so the UI has real,
// server-produced data to render. Ad-hoc dev harness, not part of the test suite.
const API = process.env.RESCUE_API_URL || 'http://localhost:8090';

const MANIFEST = `apiVersion: apps/v1
kind: Deployment
metadata:
  name: orders-api
  namespace: sovereign-demo
spec:
  replicas: 3
  selector:
    matchLabels:
      app: orders-api
  template:
    metadata:
      labels:
        app: orders-api
    spec:
      serviceAccountName: orders-api
      containers:
        - name: orders-api
          image: ghcr.io/contoso/orders-api:2.4.1
          env:
            - name: OTEL_EXPORTER_OTLP_ENDPOINT
              value: https://otel.contoso-observability.io
            - name: OIDC_ISSUER
              value: https://login.microsoftonline.com/contoso
          volumeMounts:
            - name: data
              mountPath: /var/lib/orders
      volumes:
        - name: data
          persistentVolumeClaim:
            claimName: orders-data
`;

async function call(method, path, body) {
  const response = await fetch(`${API}${path}`, {
    method,
    headers: { 'content-type': 'application/json' },
    ...(body ? { body: JSON.stringify(body) } : {}),
  });
  const text = await response.text();
  if (!response.ok) throw new Error(`${method} ${path} -> ${response.status} ${text}`);
  return text ? JSON.parse(text) : null;
}

(async () => {
  const existing = await call('GET', '/api/workloads');
  let workload = existing.find((item) => item.name === 'Orders API');

  if (!workload) {
    workload = await call('POST', '/api/workloads', {
      name: 'Orders API',
      namespace: 'sovereign-demo',
      owner: 'Payments Platform',
      environment: 'Production',
      criticality: 'Tier 1',
      rtoSeconds: 300,
      rpoSeconds: 60,
      source: 'Deployment YAML',
      manifest: MANIFEST,
    });
    console.log(`created workload ${workload.id}`);
  } else {
    console.log(`reusing workload ${workload.id}`);
  }

  console.log(`dependencies: ${workload.dependencies.length}`);
  workload.dependencies.forEach((d) => console.log(`  ${d.boundary.padEnd(8)} ${d.type.padEnd(10)} ${d.name}`));

  const run = await call('POST', `/api/workloads/${workload.id}/runs`, { mode: 'simulation', approved: false });
  console.log(`\nrun ${run.id} status=${run.status} phase=${run.phase}`);
  console.log(`scores before=${JSON.stringify(run.scores.before)} after=${JSON.stringify(run.scores.after)}`);
  console.log(`evidence=${run.evidence.length} events=${run.events.length}`);
  console.log('\nevidence requirements:');
  run.evidence.forEach((e) => console.log(`  [${e.result.padEnd(7)}] ${e.requirement}`));
})().catch((error) => { console.error(String(error.message).slice(0, 800)); process.exit(1); });
