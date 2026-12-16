// Durable single-host storage for Node 22. SQLite transactions protect one-time tokens.
import { DatabaseSync } from 'node:sqlite';
export function persistentStore(filename) {
  const db = new DatabaseSync(filename);
  db.exec('PRAGMA busy_timeout=5000; PRAGMA journal_mode=WAL; CREATE TABLE IF NOT EXISTS records (key TEXT PRIMARY KEY, value TEXT NOT NULL)');
  const read = db.prepare('SELECT value FROM records WHERE key=?');
  const write = db.prepare('INSERT INTO records(key,value) VALUES (?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value');
  const compare = db.prepare('UPDATE records SET value=? WHERE key=? AND value=?');
  const remove = db.prepare('DELETE FROM records WHERE key=? RETURNING value');
  const decode = row => row ? JSON.parse(row.value) : null;
  return {
    async get(key) { return decode(read.get(key)); },
    async put(key,value) { write.run(key,JSON.stringify(value)); },
    async replace(key,before,after) { return compare.run(JSON.stringify(after),key,JSON.stringify(before)).changes === 1; },
    async take(key) { return decode(remove.get(key)); },
    async purgeExpired(now=Date.now()) {
      return db.prepare("DELETE FROM records WHERE (key LIKE 'session:%' OR key LIKE 'oauth:%' OR key LIKE 'exchange:%' OR key LIKE 'claim:%' OR key LIKE 'download:%' OR key LIKE 'autofill:%' OR key LIKE 'export:%' OR key LIKE 'canva-return:%') AND json_extract(value,'$.expires') <= ?").run(now).changes;
    },
    close() { db.close(); }
  };
}
