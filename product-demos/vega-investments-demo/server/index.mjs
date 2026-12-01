import { resolve } from "node:path";
import { createStore } from "./store.mjs";
import { createApp } from "./app.mjs";

const store = createStore(
  process.env.VEGA_DATABASE || resolve("data/vega.sqlite"),
);
const server = createApp({ store }).listen(
  Number(process.env.PORT || 4381),
  process.env.HOST || "127.0.0.1",
  () => {
    console.log(
      `VEGA investor demo: http://${process.env.HOST || "127.0.0.1"}:${process.env.PORT || 4381}`,
    );
  },
);
for (const signal of ["SIGTERM", "SIGINT"])
  process.on(signal, () =>
    server.close(() => {
      store.close();
      process.exit(0);
    }),
  );
