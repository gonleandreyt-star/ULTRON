package com.ultron.app;

// O "timbre ULTRON": transforma a voz offline (neutra) na voz própria dele, sem internet.
// Base: voz offline "Cadu" (opção B1 escolhida pelo chefe). Feito a partir do áudio de referência dele: tom grave (~135 Hz), ressonâncias metálicas fixas perto de
// 2 kHz, 2,4 kHz e 3,6 kHz, agudos brilhantes (6-7 kHz) e um rastro curto de ambiente.
// Java puro (sem Android) para poder ser testado fora do celular.
public class FiltroVoz {

  /** Ajustes que o chefe muda por voz. */
  public static class Ajuste {
    public float tom = -0.5f;   // semitons (negativo = mais grave)
    public int robo = 4;        // 0..10: metal (ressonâncias + filtro pente)
    public int eco = 2;         // 0..10: rastro de ambiente
    public float velocidade = 0.92f;
  }

  /** Quanto o motor deve acelerar a fala para que, depois de baixar o tom, ela fique na velocidade pedida. */
  public static float velocidadeMotor(Ajuste a) {
    return a.velocidade / fator(a);
  }

  static float fator(Ajuste a) {
    return (float) Math.pow(2, a.tom / 12.0);
  }

  /** Aplica tudo. Entra e sai na mesma taxa de amostragem. */
  public static float[] aplicar(float[] x, int sr, Ajuste a) {
    float[] y = mudarTom(x, fator(a));
    // timbre da referência: sem o grave de baixo (som "processado"), corpo em 1-2,6 kHz, vale em 3 kHz,
    // brilho em 6-7 kHz e nada de chiado acima de 8,5 kHz
    y = new Biquad(Biquad.PASSA_ALTA, 190, sr, 0.8, 0).processar(y);
    y = new Biquad(Biquad.PASSA_ALTA, 190, sr, 0.8, 0).processar(y);
    y = new Biquad(Biquad.PASSA_ALTA, 150, sr, 0.7, 0).processar(y);
    y = new Biquad(Biquad.PICO, 700, sr, 1.0, -6).processar(y);
    y = new Biquad(Biquad.PICO, 4700, sr, 1.5, -3).processar(y);
    y = new Biquad(Biquad.PICO, 1400, sr, 1.0, 5).processar(y);
    y = new Biquad(Biquad.PICO, 2200, sr, 1.2, 4).processar(y);
    y = new Biquad(Biquad.PICO, 2950, sr, 1.5, -7).processar(y);
    y = new Biquad(Biquad.PICO, 6600, sr, 1.0, 7).processar(y);
    y = new Biquad(Biquad.PASSA_BAIXA, 8500, sr, 0.7, 0).processar(y);
    // ressonâncias metálicas (as faixas fixas que aparecem na voz de referência)
    double g = a.robo * 1.8;
    if (a.robo > 0) {
      y = new Biquad(Biquad.PICO, 2000, sr, 7, g).processar(y);
      y = new Biquad(Biquad.PICO, 2420, sr, 8, g * 0.9).processar(y);
      y = new Biquad(Biquad.PICO, 3620, sr, 7, g * 0.6).processar(y);
      y = pente(y, sr, 0.00113, 0.06f * a.robo);
    }
    if (a.eco > 0) y = ambiente(y, sr, 0.04f * a.eco);
    return normalizar(y, 0.89f);
  }

  // ---------- tom: reamostra (mais grave = mais lento; o motor compensa falando mais rápido) ----------
  static float[] mudarTom(float[] x, float fator) {
    if (Math.abs(fator - 1f) < 0.001f) return x;
    int n = (int) (x.length / fator);
    float[] y = new float[n];
    for (int i = 0; i < n; i++) {
      double p = i * (double) fator;
      int k = (int) p;
      double f = p - k;
      float a = x[Math.min(k, x.length - 1)];
      float b = x[Math.min(k + 1, x.length - 1)];
      y[i] = (float) (a + (b - a) * f);
    }
    return y;
  }

  // ---------- filtro pente com realimentação: o timbre metálico ----------
  static float[] pente(float[] x, int sr, double atraso, float ganho) {
    int d = Math.max(1, (int) Math.round(atraso * sr));
    float[] y = new float[x.length];
    for (int i = 0; i < x.length; i++) {
      float r = i >= d ? y[i - d] : 0f;
      y[i] = x[i] + ganho * r;
    }
    // mistura com o original para não ficar "de lata" demais
    float[] s = new float[x.length];
    for (int i = 0; i < x.length; i++) s[i] = 0.55f * x[i] + 0.45f * y[i] * (1f - ganho);
    return s;
  }

  // ---------- rastro curto de ambiente (Schroeder: 4 pentes + 2 passa-tudo) ----------
  static float[] ambiente(float[] x, int sr, float mistura) {
    double[] tempos = {0.0297, 0.0371, 0.0411, 0.0437};
    double decaimento = 0.35; // segundos para cair 60 dB
    int cauda = (int) (sr * 0.35);
    int n = x.length + cauda;
    float[] molhado = new float[n];
    for (double t : tempos) {
      int d = (int) (t * sr);
      float g = (float) Math.pow(10, -3 * t / decaimento);
      float[] buf = new float[n];
      for (int i = 0; i < n; i++) {
        float entrada = i < x.length ? x[i] : 0f;
        buf[i] = entrada + (i >= d ? g * buf[i - d] : 0f);
        molhado[i] += buf[i] * 0.25f;
      }
    }
    molhado = passaTudo(molhado, (int) (0.005 * sr), 0.7f);
    molhado = passaTudo(molhado, (int) (0.0017 * sr), 0.7f);
    float[] y = new float[n];
    for (int i = 0; i < n; i++) y[i] = (i < x.length ? x[i] : 0f) + mistura * molhado[i];
    return y;
  }

  static float[] passaTudo(float[] x, int d, float g) {
    float[] y = new float[x.length];
    for (int i = 0; i < x.length; i++) {
      float xd = i >= d ? x[i - d] : 0f;
      float yd = i >= d ? y[i - d] : 0f;
      y[i] = -g * x[i] + xd + g * yd;
    }
    return y;
  }

  static float[] normalizar(float[] y, float alvo) {
    float pico = 1e-6f;
    for (float v : y) pico = Math.max(pico, Math.abs(v));
    float k = alvo / pico;
    for (int i = 0; i < y.length; i++) y[i] *= k;
    return y;
  }

  // ---------- filtros biquad (receitas clássicas de equalizador) ----------
  static class Biquad {
    static final int PASSA_ALTA = 0, PICO = 1, PRATELEIRA_ALTA = 2, PASSA_BAIXA = 3;
    private final double b0, b1, b2, a1, a2;

    Biquad(int tipo, double freq, int sr, double q, double ganhoDb) {
      double w = 2 * Math.PI * freq / sr;
      double cos = Math.cos(w), sin = Math.sin(w);
      double alfa = sin / (2 * q);
      double A = Math.pow(10, ganhoDb / 40);
      double n0, n1, n2, d0, d1, d2;
      if (tipo == PASSA_BAIXA) {
        n0 = (1 - cos) / 2; n1 = 1 - cos; n2 = (1 - cos) / 2;
        d0 = 1 + alfa; d1 = -2 * cos; d2 = 1 - alfa;
      } else if (tipo == PASSA_ALTA) {
        n0 = (1 + cos) / 2; n1 = -(1 + cos); n2 = (1 + cos) / 2;
        d0 = 1 + alfa; d1 = -2 * cos; d2 = 1 - alfa;
      } else if (tipo == PICO) {
        n0 = 1 + alfa * A; n1 = -2 * cos; n2 = 1 - alfa * A;
        d0 = 1 + alfa / A; d1 = -2 * cos; d2 = 1 - alfa / A;
      } else {
        double raiz = 2 * Math.sqrt(A) * alfa;
        n0 = A * ((A + 1) + (A - 1) * cos + raiz);
        n1 = -2 * A * ((A - 1) + (A + 1) * cos);
        n2 = A * ((A + 1) + (A - 1) * cos - raiz);
        d0 = (A + 1) - (A - 1) * cos + raiz;
        d1 = 2 * ((A - 1) - (A + 1) * cos);
        d2 = (A + 1) - (A - 1) * cos - raiz;
      }
      b0 = n0 / d0; b1 = n1 / d0; b2 = n2 / d0; a1 = d1 / d0; a2 = d2 / d0;
    }

    float[] processar(float[] x) {
      float[] y = new float[x.length];
      double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
      for (int i = 0; i < x.length; i++) {
        double v = b0 * x[i] + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
        x2 = x1; x1 = x[i]; y2 = y1; y1 = v;
        y[i] = (float) v;
      }
      return y;
    }
  }
}
