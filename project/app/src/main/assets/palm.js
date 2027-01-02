// Açık avuç algılama: 21 el noktasından karar verir. Hem uygulamada hem testte aynı dosya kullanılır.
(function (g) {
  const uz = (a, b) => Math.hypot(a.x - b.x, a.y - b.y, (a.z || 0) - (b.z || 0));
  const uz2 = (a, b) => Math.hypot(a.x - b.x, a.y - b.y);
  const aci = (a, b, c) => { // b noktasındaki açı (derece)
    const u = [a.x - b.x, a.y - b.y, a.z - b.z], v = [c.x - b.x, c.y - b.y, c.z - b.z];
    const d = u[0] * v[0] + u[1] * v[1] + u[2] * v[2];
    return Math.acos(Math.max(-1, Math.min(1, d / (Math.hypot(...u) * Math.hypot(...v) || 1)))) * 57.2958;
  };
  // lm: normalize noktalar, oran: genişlik/yükseklik, el: modelin dediği el ("Left"/"Right"), görüntü AYNALANMAMIŞ
  function avuc(lm, oran, el) {
    const p = lm.map(q => ({ x: q.x * oran, y: q.y, z: (q.z || 0) * oran }));
    const boy = uz2(p[0], p[9]) || 1e-6;
    const parmak = [5, 9, 13, 17].map(i => aci(p[i], p[i + 1], p[i + 2]) > 130 && aci(p[i], p[i + 1], p[i + 3]) > 130 &&
      uz2(p[i + 3], p[0]) > uz2(p[i + 1], p[0]) * 1.08);
    const yukari = p[12].y < p[9].y && p[9].y < p[0].y && Math.abs(p[12].x - p[0].x) < (p[0].y - p[12].y) * 1.4;
    const genis = uz2(p[5], p[17]) / boy;                       // el kameraya dönükse geniş görünür
    const bas = uz2(p[4], p[9]) / boy;                          // başparmak avuca katlanmamış
    const yuz = (p[5].x - p[0].x) * (p[17].y - p[0].y) - (p[5].y - p[0].y) * (p[17].x - p[0].x);
    const onYuz = el === 'Left' ? yuz < 0 : yuz > 0;
    const tamam = parmak.every(Boolean) && yukari && genis > 0.36 && bas > 0.32;   // avuç içi ya da sırtı fark etmez
    const neden = tamam ? '' : !yukari ? 'parmakların yukarı baksın' : !parmak.every(Boolean) ? 'dört parmağını da düz aç' : bas <= 0.32 ? 'başparmağını yana aç' : 'elini kameraya düz çevir';
    return { tamam, neden, parmak, yukari, genis, bas, onYuz, boy, x: (p[0].x + p[9].x) / 2 / oran, y: (p[0].y + p[9].y) / 2 };
  }
  // Yumruk (kapalı el) algılama: 4 parmak ucu bileğe, açık avuçtakinden daha yakın olmalı
  function yumruk(lm, oran) {
    const p = lm.map(q => ({ x: q.x * oran, y: q.y, z: (q.z || 0) * oran }));
    const boy = uz2(p[0], p[9]) || 1e-6;
    const kivrik = [[5, 8], [9, 12], [13, 16], [17, 20]].map(([mcp, uc]) => uz2(p[uc], p[0]) < uz2(p[mcp], p[0]) * 0.92);
    const merkez = { x: (p[0].x + p[9].x) / 2, y: (p[0].y + p[9].y) / 2 };
    const sikilik = [8, 12, 16, 20].every(i => uz2(p[i], merkez) < boy * 0.85);
    const kacTane = kivrik.filter(Boolean).length;
    const tamam = kacTane >= 4 && sikilik;
    const neden = tamam ? '' : kacTane < 4 ? 'parmakları daha sıkı kapat' : 'eli biraz daha yumruk yap';
    return { tamam, neden, kacTane, boy, x: merkez.x / oran, y: merkez.y };
  }
  // 1 saniye sabit tutma + tekrar için eli indirme şartı
  class Tutma {
    constructor(sure = 1000) { this.sure = sure; this.sifirla(); }
    sifirla() { this.bas = null; this.son = -1e9; this.kilit = false; this.yer = null; this.kareler = 0; }
    // a: avuc() sonucu ya da null. Dönen: {oran:0..1, tetik:bool}
    kare(a, t) {
      if (a && a.tamam) {
        const kaydi = this.yer && Math.hypot(a.x - this.yer.x, a.y - this.yer.y) > a.boy * 0.9;
        this.son = t;
        if (this.kilit) return { oran: 1, tetik: false };
        if (this.bas === null || kaydi) { this.bas = t; this.kareler = 0; this.yer = { x: a.x, y: a.y }; }
        this.kareler++;
        this.yer.x += (a.x - this.yer.x) * 0.15; this.yer.y += (a.y - this.yer.y) * 0.15;
        const o = Math.min(1, (t - this.bas) / this.sure);
        if (o >= 1 && this.kareler >= 3) { this.kilit = true; return { oran: 1, tetik: true }; }
        return { oran: o, tetik: false };
      }
      const ara = t - this.son;
      if (this.kilit) { if (ara > 600) { this.kilit = false; this.bas = null; this.yer = null; } return { oran: this.kilit ? 1 : 0, tetik: false }; }
      if (ara > 450) { this.bas = null; this.yer = null; return { oran: 0, tetik: false }; }
      return { oran: this.bas === null ? 0 : Math.min(0.99, (this.son - this.bas) / this.sure), tetik: false };
    }
  }
  g.Palm = { avuc, yumruk, Tutma };
})(typeof window !== 'undefined' ? window : globalThis);
