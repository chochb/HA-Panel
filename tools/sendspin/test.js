import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import vm from "node:vm";

// Test the actual packaged JS without connecting to a server or opening audio.
const window = {addEventListener() {}};
vm.runInNewContext(readFileSync("../../app/src/main/assets/sendspin.js","utf8"),
  {window, TextEncoder, TextDecoder, URL, atob, btoa, crypto, console, navigator:{userAgent:"Android"}});
const gain = {setTargetAtTime(value) {this.value = value}};
const context = {createGain: () => ({context, gain, connect(){}})};
window.duck(true);
window.routeMusic({context, connect(){}});
assert.equal(gain.value, 0.1);
window.duck(false);
assert.equal(gain.value, 1);
window.duck(true);
assert.equal(gain.value, 0.1);
