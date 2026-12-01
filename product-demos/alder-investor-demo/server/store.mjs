import { DatabaseSync } from "node:sqlite";
import { randomBytes, randomUUID, createHash } from "node:crypto";
import { mkdirSync } from "node:fs";
import { dirname } from "node:path";
import { initialApplication } from "./fixtures.mjs";

export function createStore(filename = ":memory:") {
  if (filename !== ":memory:")
    mkdirSync(dirname(filename), { recursive: true, mode: 0o700 });
  const db = new DatabaseSync(filename);
  db.exec(`PRAGMA journal_mode=WAL;
    CREATE TABLE IF NOT EXISTS sessions (id TEXT PRIMARY KEY, csrf TEXT NOT NULL, expires INTEGER NOT NULL, application TEXT NOT NULL, conversation TEXT, messages TEXT NOT NULL DEFAULT '[]');
    CREATE TABLE IF NOT EXISTS uploads (id TEXT PRIMARY KEY, owner TEXT NOT NULL, name TEXT NOT NULL, type TEXT NOT NULL, data BLOB NOT NULL, created TEXT NOT NULL);
    CREATE TABLE IF NOT EXISTS receipts (owner TEXT NOT NULL, key TEXT NOT NULL, hash TEXT NOT NULL, result TEXT NOT NULL, PRIMARY KEY(owner,key));`);
  const decode = (row) =>
    row
      ? {
          ...row,
          application: JSON.parse(row.application),
          messages: JSON.parse(row.messages),
        }
      : null;
  return {
    close: () => db.close(),
    createSession() {
      db.prepare(
        "DELETE FROM uploads WHERE owner IN (SELECT id FROM sessions WHERE expires < ?)",
      ).run(Date.now());
      db.prepare(
        "DELETE FROM receipts WHERE owner IN (SELECT id FROM sessions WHERE expires < ?)",
      ).run(Date.now());
      db.prepare("DELETE FROM sessions WHERE expires < ?").run(Date.now());
      const id = randomBytes(24).toString("hex"),
        csrf = randomBytes(24).toString("hex");
      db.prepare(
        "INSERT INTO sessions(id,csrf,expires,application) VALUES(?,?,?,?)",
      ).run(
        id,
        csrf,
        Date.now() + 8 * 3600_000,
        JSON.stringify(initialApplication()),
      );
      return this.session(id);
    },
    session(id) {
      return decode(
        db
          .prepare("SELECT * FROM sessions WHERE id=? AND expires>?")
          .get(id || "", Date.now()),
      );
    },
    saveApplication(id, application, event) {
      const current = this.session(id);
      if (!current) throw new Error("SESSION_EXPIRED");
      const changed = [
        "contactName",
        "email",
        "declarationsConfirmed",
        "registryReceived",
        "registryUploadId",
        "prepared",
      ].some((key) => current.application[key] !== application[key]);
      const status =
        current.application.status === "REVIEW_REQUESTED" && changed
          ? "DRAFT"
          : application.status;
      const next = {
        ...application,
        status,
        revision: current.application.revision + 1,
        updatedAt: new Date().toISOString(),
        activity: [
          { id: randomUUID(), label: event, at: new Date().toISOString() },
          ...current.application.activity,
        ].slice(0, 40),
      };
      db.prepare("UPDATE sessions SET application=? WHERE id=?").run(
        JSON.stringify(next),
        id,
      );
      return next;
    },
    saveConversation(id, conversation, messages) {
      db.prepare(
        "UPDATE sessions SET conversation=?,messages=? WHERE id=?",
      ).run(conversation, JSON.stringify(messages.slice(-60)), id);
    },
    addUpload(id, name, type, data) {
      const count = db
        .prepare("SELECT COUNT(*) AS count FROM uploads WHERE owner=?")
        .get(id).count;
      if (count >= 10)
        throw Object.assign(
          new Error("Remove an uploaded file before adding more."),
          { status: 409 },
        );
      const upload = {
        id: randomUUID(),
        name,
        type,
        created: new Date().toISOString(),
        size: data.length,
        status: "RECEIVED_UNVERIFIED",
      };
      db.prepare("INSERT INTO uploads VALUES(?,?,?,?,?,?)").run(
        upload.id,
        id,
        name,
        type,
        data,
        upload.created,
      );
      return upload;
    },
    uploads(id) {
      return db
        .prepare(
          "SELECT id,name,type,created,length(data) AS size FROM uploads WHERE owner=? ORDER BY created DESC",
        )
        .all(id)
        .map((u) => ({ ...u, status: "RECEIVED_UNVERIFIED" }));
    },
    upload(id, uploadId) {
      return db
        .prepare("SELECT * FROM uploads WHERE owner=? AND id=?")
        .get(id, uploadId);
    },
    reset(id) {
      db.prepare("DELETE FROM uploads WHERE owner=?").run(id);
      return this.saveApplication(
        id,
        initialApplication(),
        "Demo application reset by you",
      );
    },
    once(id, key, input, action) {
      if (!key || typeof key !== "string" || key.length > 200)
        throw Object.assign(new Error("A valid idempotency key is required."), {
          status: 400,
        });
      const hash = createHash("sha256")
        .update(JSON.stringify(input))
        .digest("hex");
      const prior = db
        .prepare("SELECT * FROM receipts WHERE owner=? AND key=?")
        .get(id, key);
      if (prior) {
        if (prior.hash !== hash)
          throw Object.assign(
            new Error(
              "The operation key was already used for different input.",
            ),
            { status: 409 },
          );
        return JSON.parse(prior.result);
      }
      db.exec("BEGIN IMMEDIATE");
      try {
        const result = action();
        db.prepare("INSERT INTO receipts VALUES(?,?,?,?)").run(
          id,
          key,
          hash,
          JSON.stringify(result),
        );
        db.exec("COMMIT");
        return result;
      } catch (error) {
        db.exec("ROLLBACK");
        throw error;
      }
    },
  };
}
