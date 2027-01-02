// El tanıma: avuç bulma + 21 nokta. Modeller işlemcide çalışır, ekran kartı (WebGL) kullanılmaz.
(function (g) {
  const N = 192, M = 224, CAPA = [];
  for (const [n, k] of [[24, 2], [12, 6]]) for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) for (let i = 0; i < k; i++) CAPA.push((x + .5) / n, (y + .5) / n);
  const yeni = n => { const c = document.createElement('canvas'); c.width = c.height = n; const x = c.getContext('2d', { willReadFrequently: true, alpha: false }); return x; };
  let avuc, nokta, cN, cM; const bN = new Float32Array(N * N * 3), bM = new Float32Array(M * M * 3);
  let kazanc = 1, izlenen = null;
  const sig = x => 1 / (1 + Math.exp(-Math.max(-60, Math.min(60, x))));
  async function baslat() {
    tflite.setWasmPath('el/');
    await tf.setBackend('cpu'); await tf.ready();
    [avuc, nokta] = await Promise.all(['el/avuc.tflite', 'el/nokta.tflite'].map(u => tflite.loadTFLiteModel(u, { numThreads: 1 })));
    cN = yeni(N); cM = yeni(M);
  }
  function oku(ctx, n, buf) { const d = ctx.getImageData(0, 0, n, n).data, k = kazanc / 255; for (let i = 0, j = 0; i < d.length; i += 4) { buf[j++] = Math.min(1, d[i] * k); buf[j++] = Math.min(1, d[i + 1] * k); buf[j++] = Math.min(1, d[i + 2] * k); } }
  function calistir(m, buf, n) {
    const t = tf.tensor(buf, [1, n, n, 3], 'float32'); const o = m.predict(t); t.dispose();
    const r = {}; for (const k in o) { r[k] = o[k].dataSync(); o[k].dispose(); } return r;
  }
  // bölge: [x,y,ölçek] (0..1). Sonuç: piksel cinsinden döndürülmüş kareler
  function avucAra(v, vw, vh, b) {
    const sx = b[0] * vw, sy = b[1] * vh, sw = b[2] * vw, sh = b[2] * vh, s = N / Math.max(sw, sh), ox = (N - sw * s) / 2, oy = (N - sh * s) / 2;
    cN.fillStyle = '#000'; cN.fillRect(0, 0, N, N); cN.drawImage(v, sx, sy, sw, sh, ox, oy, sw * s, sh * s); oku(cN, N, bN);
    const o = calistir(avuc, bN, N); let kutu, puan; for (const k in o) o[k].length === 2016 ? puan = o[k] : kutu = o[k];
    const l = [];
    for (let i = 0; i < 2016; i++) { if (puan[i] < 0) continue; const j = i * 18, ax = CAPA[2 * i] * N, ay = CAPA[2 * i + 1] * N; l.push({ p: sig(puan[i]), x: kutu[j] + ax, y: kutu[j + 1] + ay, w: kutu[j + 2], h: kutu[j + 3], k0: [kutu[j + 4] + ax, kutu[j + 5] + ay], k2: [kutu[j + 8] + ax, kutu[j + 9] + ay] }); }
    l.sort((a, c) => c.p - a.p); const sec = [];
    for (const a of l) { if (sec.length < 2 && sec.every(c => Math.hypot(a.x - c.x, a.y - c.y) > Math.max(a.w, c.w) * .5)) sec.push(a); }
    const px = q => [(q[0] - ox) / s + sx, (q[1] - oy) / s + sy];
    return sec.map(a => { const c = px([a.x, a.y]), k0 = px(a.k0), k2 = px(a.k2), d = Math.max(a.w, a.h) / s, r = Math.PI / 2 - Math.atan2(-(k2[1] - k0[1]), k2[0] - k0[0]); return { cx: c[0] + d * .5 * Math.sin(r), cy: c[1] - d * .5 * Math.cos(r), d: d * 2.6, r }; });
  }
  function noktaBul(v, vw, vh, q) {
    cM.setTransform(1, 0, 0, 1, 0, 0); cM.fillStyle = '#000'; cM.fillRect(0, 0, M, M);
    const s = M / q.d; cM.translate(M / 2, M / 2); cM.rotate(-q.r); cM.scale(s, s); cM.translate(-q.cx, -q.cy); cM.drawImage(v, 0, 0, vw, vh); oku(cM, M, bM);
    const o = calistir(nokta, bM, M), p = o.Identity, skor = o.Identity_1[0]; if (!(skor > .5)) return null;
    const c = Math.cos(q.r), n = Math.sin(q.r), lm = [];
    for (let i = 0; i < 21; i++) { const x = (p[3 * i] / M - .5) * q.d, y = (p[3 * i + 1] / M - .5) * q.d; lm.push({ x: (q.cx + x * c - y * n) / vw, y: (q.cy + x * n + y * c) / vh, z: p[3 * i + 2] / M * q.d / vw }); }
    return { lm, skor, el: o.Identity_2[0] > .5 ? 'Right' : 'Left' };
  }
  function sonrakiKare(lm, vw, vh) { // bir sonraki karede aynı eli tekrar aramadan bul
    const P = i => [lm[i].x * vw, lm[i].y * vh], a = P(0), h = [(P(5)[0] + P(13)[0]) / 4 + P(9)[0] / 2, (P(5)[1] + P(13)[1]) / 4 + P(9)[1] / 2];
    const r = Math.PI / 2 - Math.atan2(-(h[1] - a[1]), h[0] - a[0]), c = Math.cos(-r), n = Math.sin(-r); let x0 = 1e9, x1 = -1e9, y0 = 1e9, y1 = -1e9;
    for (const i of [0, 1, 2, 3, 5, 6, 9, 10, 13, 14, 17, 18]) { const [x, y] = P(i), X = x * c - y * n, Y = x * n + y * c; x0 = Math.min(x0, X); x1 = Math.max(x1, X); y0 = Math.min(y0, Y); y1 = Math.max(y1, Y); }
    const w = x1 - x0, hh = y1 - y0, X = (x0 + x1) / 2, Y = (y0 + y1) / 2 - hh * .1, C = Math.cos(r), S = Math.sin(r);
    return { cx: X * C - Y * S, cy: X * S + Y * C, d: Math.max(w, hh) * 2, r };
  }
  // iyiMi(lm) -> true ise o el izlenir
  function bul(v, vw, vh, bolge, iyiMi) {
    if (izlenen) { const e = noktaBul(v, vw, vh, izlenen); if (e) { izlenen = iyiMi(e) ? sonrakiKare(e.lm, vw, vh) : null; return [e]; } izlenen = null; }
    const l = []; for (const q of avucAra(v, vw, vh, bolge)) { const e = noktaBul(v, vw, vh, q); if (e) { l.push(e); if (iyiMi(e)) { izlenen = sonrakiKare(e.lm, vw, vh); return l; } } }
    return l;
  }
  g.El = { baslat, bul, unut() { izlenen = null; }, aydinlat(k) { kazanc = k; } };
})(window);
