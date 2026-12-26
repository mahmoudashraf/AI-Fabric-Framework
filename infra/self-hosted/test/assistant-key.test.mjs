import test from 'node:test';
import assert from 'node:assert/strict';
import {correctedEncoding} from '../lab/repair-assistant-key.mjs';

test('repairs only the encoding of the original 32 bytes before any session exists',()=>{
  const hex='ab'.repeat(32),value=correctedEncoding(hex,0);
  assert.equal(Buffer.from(value,'base64').toString('hex'),hex);
  assert.equal(correctedEncoding(value,3),value);
});
test('does not replace an unknown key or reinterpret a used installation',()=>{
  for(const value of ['', 'not-a-key', 'a'.repeat(63), 'a'.repeat(65)]) assert.throws(()=>correctedEncoding(value,0));
  assert.throws(()=>correctedEncoding('ab'.repeat(32),1));
});
