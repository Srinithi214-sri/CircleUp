// "Ring ring" every 3 seconds, made by the browser so no sound file is needed. Returns a function that stops it.
// Browsers stay silent until you've clicked or typed something on the page once; the pop-up still shows.
export function startRinging() {
  const audio = new AudioContext();

  function beep(at) {
    const tone = audio.createOscillator();
    const volume = audio.createGain();
    tone.frequency.value = 480;
    volume.gain.setValueAtTime(0, at);
    volume.gain.linearRampToValueAtTime(0.15, at + 0.03);
    volume.gain.setValueAtTime(0.15, at + 0.35);
    volume.gain.linearRampToValueAtTime(0, at + 0.4);
    tone.connect(volume).connect(audio.destination);
    tone.start(at);
    tone.stop(at + 0.4);
  }

  function ring() {
    if (audio.state !== 'running') return;
    beep(audio.currentTime);
    beep(audio.currentTime + 0.6);
  }

  audio.resume().then(ring, () => {});
  const timer = setInterval(ring, 3000);
  return () => {
    clearInterval(timer);
    audio.close();
  };
}
