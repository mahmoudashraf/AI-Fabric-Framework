export function blockServiceWorkerRegistration() {
  // Opaque sandbox frames throw on this getter; never weaken their isolation for a proof runner.
  let worker;
  try { worker = navigator.serviceWorker; } catch { return; }
  if (worker) worker.register = async () => { throw new Error('Proof runner forbids service worker registration.'); };
}

export async function guardProofServiceWorkers(context, onUnexpectedWorker) {
  await context.addInitScript(blockServiceWorkerRegistration);
  context.on('serviceworker', onUnexpectedWorker);
}
