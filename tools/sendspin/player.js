import {SendspinPlayer} from "@sendspin/sendspin-js";

let fader, quiet = false, player, code;
window.routeMusic = source => {
  const ctx = source.context;
  fader = ctx.createGain();
  fader.gain.value = quiet ? 0.1 : 1;
  source.connect(fader);
  fader.connect(ctx.destination);
};
window.duck = active => {
  quiet = active;
  if (fader) fader.gain.setTargetAtTime(active ? 0.1 : 1, fader.context.currentTime, active ? 0.025 : 0.12);
};
window.startPanel = async (url, clientName) => {
  player = new SendspinPlayer({
    url, clientName, productName: "HA Panel", correctionMode: "sync",
    codecs: ["pcm"], unpairedAccess: false,
    onPairingCode: value => { code = value; },
    pairingCodeFormats: ["digits"]
  });
  setInterval(() => {
    document.title = code ? "Pair: " + code : player.isPlaying ? "Playing" :
      player.isConnected ? "Connected" : "Connecting";
  }, 1000);
  if (!localStorage.getItem("panel-volume-initialized")) {
    player.setVolume(25);
    localStorage.setItem("panel-volume-initialized", "1");
  }
  await player.unlock();
  await player.connect();
};
window.addEventListener("pagehide", () => player?.destroy());
