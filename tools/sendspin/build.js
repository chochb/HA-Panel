import {build} from "esbuild";
import {readFileSync, writeFileSync} from "node:fs";

const assets = "../../app/src/main/assets/";
// Insert a separate output fader. Never send a temporary volume to the group.
await build({
  entryPoints: ["player.js"], bundle: true, minify: true, target: "chrome100",
  outfile: assets + "sendspin.js",
  plugins: [{
    name: "assist-fader",
    setup(builder) {
      // Only PCM is advertised. Leave the optional Opus WASM decoder out of the APK.
      builder.onResolve({filter: /^opus-encdec\//}, () => ({path: "pcm-only", namespace: "pcm"}));
      builder.onLoad({filter: /.*/, namespace: "pcm"}, () => ({contents: "throw Error(\"Opus not enabled\")"}));
      builder.onLoad({filter: /sendspin-js\/dist\/audio\/scheduler\.js$/}, ({path}) => {
        const source = readFileSync(path, "utf8");
        const output = "this.gainNode.connect(this.audioContext.destination)";
        if (!source.includes(output)) throw Error("Review Sendspin audio routing");
        return {contents: source.replaceAll(output, "window.routeMusic(this.gainNode)")};
      });
    }
  }]
});
const licenses = ["@sendspin/sendspin-js", "@noble/ciphers", "@noble/hashes", "@noble/curves", "opus-encdec"];
writeFileSync(assets + "sendspin-LICENSE.txt", licenses.map(name =>
  name + "\n" + readFileSync("node_modules/" + name + (name === "opus-encdec" ? "/LICENSE.md" : "/LICENSE"), "utf8").trim()
).join("\n\n") + "\n");
