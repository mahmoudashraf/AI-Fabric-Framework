import {mkdtempSync,readFileSync,renameSync,rmSync} from 'node:fs';
import path from 'node:path';
import {envText,fail,json,normalizeConfig,privateWrite} from './lib.mjs';
import {databaseEnv,external,probe,sql,stageDatabase} from './database.mjs';
import {schema} from './checkpoint.mjs';

export function recordSchema(rt) {
  privateWrite(rt.state,'database-binding.json',json({installationId:rt.identity.installationId,schema:schema(rt)}));
}

export function verifySchema(rt) {
  const binding=JSON.parse(readFileSync(path.join(rt.state,'database-binding.json'),'utf8'));
  fail(binding.installationId===rt.identity.installationId && schema(rt)===binding.schema,
    'External database migration history differs from this installation');
}

// Only the external connection can change. Identity and release inventory come from recovered state.
export function attach(rt, descriptor) {
  fail(external(rt.config) && rt.initialized,'Restore the initialized external installation state first');
  const {installationId,platformDatabase:db}=descriptor;
  fail(installationId===rt.identity.installationId && descriptor.sourceFenced===true &&
    db?.operation==='attach-existing','Confirm matching installation and fence the previous writer');
  const config=normalizeConfig({...rt.config, platformDatabase:db});
  fail(db.database===rt.config.platformDatabase.database && db.appRole===rt.config.platformDatabase.appRole &&
    db.labNetwork===rt.config.platformDatabase.labNetwork,'Only rebind the existing database and service role');
  fail(!rt.compose('ps','-q','api'),'Stop the API before switching endpoints');
  const binding=JSON.parse(readFileSync(path.join(rt.state,'database-binding.json'),'utf8'));
  const stage=mkdtempSync(path.join(rt.state,'.attach-'));
  try {
    stageDatabase(db,stage);
    const backend={...rt.backend,...databaseEnv(db)};
    const next={...rt,state:stage,config,backend};
    probe(next);
    fail(binding.installationId===installationId && schema(next)===binding.schema,'Unrecognized schema for this installation');
    fail(sql(next,`SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
      AND usename=current_user AND pid<>pg_backend_pid()`)==='0','Existing writer sessions must be drained');
    privateWrite(stage,'backend.env',envText(backend));
    privateWrite(stage,'installation.json',json({...rt.identity,config}));
    for(const name of ['platform-root.pem','platform-password','backend.env','installation.json'])
      renameSync(path.join(stage,name),path.join(rt.state,name));
    console.log('Verified existing installation. Connection updated; API remains stopped.');
  } finally {rmSync(stage,{recursive:true,force:true});}
}
