// Offline: the only HTTP endpoint is the temporary Java loopback fixture.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
const root = process.env.PI_AI_DIST || '/opt/dsh/node_modules/@earendil-works/pi-ai/dist';
const {stream} = await import(`${root}/api/openai-completions.js`);
const {normalizeContext} = await import(`${root}/utils/transcript.js`);
const {port, key} = JSON.parse(readFileSync(0,'utf8'));
assert(Number.isInteger(port) && port>0 && port<65536);
const model = {id:'gpt-6.3-astra', name:'Astra fixture', provider:'local-fixture', api:'openai-completions',
  baseUrl:`http://127.0.0.1:${port}/v1`,reasoning:true,input:['text'],contextWindow:65536,maxTokens:4096,
  cost:{input:0,output:0,cacheRead:0,cacheWrite:0},compat:{supportsReasoningEffort:true}};
const context = normalizeContext({systemPrompt:'Offline integration test.',tools:[{
  name:'add_one',description:'Add one to a number',parameters:{type:'object',properties:{n:{type:'integer'}},required:['n']}
}],messages:[{role:'user',content:'Add one to 41.',timestamp:1}]});
async function run(first){
  const result = stream(model,context,{apiKey:key,reasoningEffort:'medium',maxRetries:0,timeoutMs:9000,
    onResponse:()=>{if(first)console.log('headers');}});
  let summary='',signalled=false;
  for await (const event of result) {
    if(event.type==='thinking_delta')summary+=event.delta;
    if(event.type==='toolcall_delta' && event.delta && !signalled){signalled=true;console.log('tool');}
    if(event.type==='error')throw new Error('pi-ai returned error: '+event.error.errorMessage);
  }
  if(first){assert.equal(summary,'Checking numbers');assert(signalled);}
  return await result.result();
}
const first = await run(true);
assert.equal(first.stopReason,'toolUse');
const calls=first.content.filter(x=>x.type==='toolCall');
assert.equal(calls.length,1);const [call]=calls;
assert.equal(call.name,'add_one');assert.deepEqual(call.arguments,{n:41});
context.messages.push(first,{role:'toolResult',toolCallId:call.id,toolName:call.name,
  content:[{type:'text',text:String(call.arguments.n+1)}],isError:false,timestamp:2});
const final=await run(false);
assert.equal(final.stopReason,'stop');assert.equal(final.content.find(c=>c.type==='text').text,'42');
console.log('complete');
