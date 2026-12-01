import { createServer } from "vite";
import { resolve } from "node:path";
import { createStore } from "./store.mjs";
import { createApp } from "./app.mjs";

const store = createStore(resolve("data/alder.sqlite"));
const api = createApp({
  store,
  env: { ...process.env, ALDER_PUBLIC_ORIGIN: "http://127.0.0.1:4380" },
}).listen(4381, "127.0.0.1");
const vite = await createServer();
await vite.listen();
vite.printUrls();
for (const signal of ["SIGTERM", "SIGINT"])
  process.on(signal, async () => {
    await vite.close();
    api.close(() => {
      store.close();
      process.exit(0);
    });
  });
