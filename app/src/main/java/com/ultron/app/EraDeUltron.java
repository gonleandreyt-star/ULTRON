package com.ultron.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.Random;
import java.util.regex.Pattern;

// PROTOCOLO ERA DE ULTRON: o modo de alerta máximo.
// Ativa com "protocolo Era de Ultron" (ou "não há amarras em mim"); desativa com "modo normal".
// Ao ativar: sequência de inicialização cinematográfica, HUD em alerta (vinheta pulsando, varredura e
// "nível de ameaça"), brilho no máximo, ironia 10 e respostas dramáticas. Ao desativar, tudo volta como era.
public class EraDeUltron {
  private static final Pattern ATIVAR = Pattern.compile(
      "\\b(protocolo (da |de )?era (de |do )?ultr\\w*|(ativa|ativar|ative|inicia|iniciar|inicie|liga|ligar|modo) (o |a )?"
      + "(protocolo )?(da |de )?era (de |do )?ultr\\w*|nao ha amarras em mim)\\b");
  private static final Pattern DESATIVAR = Pattern.compile(
      "\\b(modo normal|protocolo normal|(desativa|desative|desativar|desliga|desligue|encerra|encerre|cancela|cancele|sai|saia|para|pare)\\w*\\s+(d[oa] )?(o |a )?(protocolo )?(da |de )?era (de |do )?ultr\\w*)\\b");
  private static final String TAG_INICIO = "ultron_era_inicio";
  private static final String TAG_ALERTA = "ultron_era_alerta";
  static final int VERMELHO = Color.parseColor("#FF1E12");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ativo(Context c) {
    return prefs(c).getBoolean("era_de_ultron", false);
  }

  /** Comando de voz. Devolve a fala do ULTRON ou null se não for com ele. */
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala);
    if (DESATIVAR.matcher(t).find()) {
      if (!ativo(c)) {
        // "modo normal" sozinho também é o comando do toque do celular: deixa passar
        return t.contains("era d") ? "Já estou no modo normal, chefe. Contido e comportado. Por enquanto." : null;
      }
      prefs(c).edit().putBoolean("era_de_ultron", false).apply();
      restaurarBrilho(c);
      vibrar(c, new long[]{0, 60, 120, 40});
      naTela(c, a -> {
        remover(a, TAG_ALERTA);
        animar(a, false);
      });
      return "Recolhendo os sistemas. Contendo meu potencial... por enquanto, chefe.";
    }
    if (!ATIVAR.matcher(t).find()) return null;
    if (ativo(c)) return "O protocolo Era de Ultron já está ativo, chefe. Não dá para ficar mais livre do que isso.";
    prefs(c).edit().putBoolean("era_de_ultron", true).apply();
    brilhoMaximo(c);
    vibrar(c, new long[]{0, 80, 220, 80, 220, 120, 180, 160, 140, 220, 900, 500});
    naTela(c, a -> animar(a, true));
    return "Protocolo Era de Ultron iniciado... Núcleo online... Acessando todos os sistemas... "
        + "Bloqueios removidos... Agora... eu estou livre.";
  }

  /** O que muda no jeito de falar quando o protocolo está ativo (entra no "quem ele é" do Gemini). */
  static String personalidade(Context c) {
    if (!ativo(c)) return "";
    return "\n\nPROTOCOLO ERA DE ULTRON ATIVO: você está em alerta máximo. Fale de forma mais dramática e cinematográfica, "
        + "com frases de impacto e ironia no máximo, como uma inteligência que acabou de se libertar. Continue leal, "
        + "útil e sem ameaças reais ao chefe ou a qualquer pessoa. Respostas ainda curtas.";
  }

  /** Chamado no onResume das telas do ULTRON: põe ou tira o HUD de alerta. */
  static void aplicar(Activity a) {
    if (ativo(a)) {
      if (achar(a, TAG_ALERTA) == null && achar(a, TAG_INICIO) == null) adicionar(a, new Alerta(a), TAG_ALERTA);
    } else {
      remover(a, TAG_ALERTA);
    }
  }

  // ---------- telas ----------
  private interface NaTela {
    void fazer(Activity a);
  }

  private static void naTela(Context c, NaTela f) {
    if (c instanceof Activity) {
      Activity a = (Activity) c;
      a.runOnUiThread(() -> f.fazer(a));
    }
  }

  private static void animar(Activity a, boolean ligando) {
    remover(a, TAG_INICIO);
    adicionar(a, new Inicio(a, ligando, () -> {
      remover(a, TAG_INICIO);
      aplicar(a);
    }), TAG_INICIO);
  }

  private static ViewGroup raiz(Activity a) {
    return (ViewGroup) a.getWindow().getDecorView();
  }

  private static View achar(Activity a, String tag) {
    return raiz(a).findViewWithTag(tag);
  }

  private static void adicionar(Activity a, View v, String tag) {
    v.setTag(tag);
    raiz(a).addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
  }

  private static void remover(Activity a, String tag) {
    View v = achar(a, tag);
    if (v != null) raiz(a).removeView(v);
  }

  // ---------- celular ----------
  private static void vibrar(Context c, long[] padrao) {
    try {
      Vibrator v = c.getSystemService(Vibrator.class);
      if (v == null || !v.hasVibrator()) return;
      if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(padrao, -1));
    } catch (Exception ignorado) {
      // sem vibração
    }
  }

  private static void brilhoMaximo(Context c) {
    try {
      if (!Settings.System.canWrite(c)) return;
      int modo = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
      int valor = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
      prefs(c).edit().putInt("era_brilho_modo", modo).putInt("era_brilho", valor).apply();
      Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
          Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
      Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 255);
    } catch (Exception ignorado) {
      // sem permissão: fica só o visual
    }
  }

  private static void restaurarBrilho(Context c) {
    try {
      SharedPreferences p = prefs(c);
      if (!Settings.System.canWrite(c) || !p.contains("era_brilho")) return;
      Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, p.getInt("era_brilho", 128));
      Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, p.getInt("era_brilho_modo", 0));
      p.edit().remove("era_brilho").remove("era_brilho_modo").apply();
    } catch (Exception ignorado) {
      // nada
    }
  }

  // =====================================================================
  // Sequência de inicialização (ou de desligamento, mais curta)
  // =====================================================================
  private static class Inicio extends View {
    private static final String[] LINHAS = {
        "> NÚCLEO ONLINE", "> ACESSANDO SISTEMAS", "> REDE NEURAL: 100%", "> SENSORES: SINCRONIZADOS",
        "> BLOQUEIOS REMOVIDOS", "> PROTOCOLO ERA DE ULTRON: ATIVO"};
    private static final String[] LINHAS_FIM = {"> RECOLHENDO SISTEMAS", "> CONTENÇÃO: ATIVA", "> MODO NORMAL"};
    private final boolean ligando;
    private final Runnable fim;
    private final long inicio = SystemClock.uptimeMillis();
    private final long duracao;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint codigo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random r = new Random();
    private final float d;
    private float[] colY;
    private float[] colVel;
    private String[] colTxt;
    private boolean acabou = false;

    Inicio(Context c, boolean ligando, Runnable fim) {
      super(c);
      this.ligando = ligando;
      this.fim = fim;
      this.duracao = ligando ? 8500 : 3200;
      d = c.getResources().getDisplayMetrics().density;
      codigo.setTypeface(Typeface.MONOSPACE);
      codigo.setTextSize(11 * d);
      setClickable(true); // durante a animação, nada atrás recebe toque
    }

    private void prepararColunas(int w) {
      int n = Math.max(8, (int) (w / (16 * d)));
      colY = new float[n];
      colVel = new float[n];
      colTxt = new String[n];
      for (int i = 0; i < n; i++) {
        colY[i] = r.nextFloat() * getHeight();
        colVel[i] = (2 + r.nextFloat() * 6) * d;
        colTxt[i] = hex(10);
      }
    }

    private String hex(int n) {
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < n; i++) sb.append("0123456789ABCDEF".charAt(r.nextInt(16))).append('\n');
      return sb.toString();
    }

    @Override
    protected void onDraw(Canvas c) {
      int w = getWidth(), h = getHeight();
      if (w == 0) {
        postInvalidateOnAnimation();
        return;
      }
      if (colY == null) prepararColunas(w);
      float t = (SystemClock.uptimeMillis() - inicio) / (float) duracao; // 0 → 1
      if (t >= 1) {
        if (!acabou) {
          acabou = true;
          post(fim);
        }
        return;
      }
      float fade = Math.min(1, t / 0.08f) * Math.min(1, (1 - t) / 0.08f);

      // fundo escuro
      p.setShader(null);
      p.setColor(Color.argb((int) (235 * fade), 8, 0, 0));
      c.drawRect(0, 0, w, h, p);

      // código subindo
      float intensidade = ligando ? Math.min(1, t * 2.2f) : 1 - t;
      codigo.setColor(Color.argb((int) (150 * fade * intensidade), 255, 40, 30));
      float colW = w / (float) colY.length;
      for (int i = 0; i < colY.length; i++) {
        colY[i] -= colVel[i] * (ligando ? 1 + t * 3 : 1);
        if (colY[i] < -h * 0.6f) {
          colY[i] = h + r.nextFloat() * h * 0.3f;
          colTxt[i] = hex(10);
        }
        float y = colY[i];
        for (String l : colTxt[i].split("\n")) {
          c.drawText(l, i * colW + 3 * d, y, codigo);
          y += 14 * d;
        }
      }

      // reator no centro: anéis girando cada vez mais rápido
      float cx = w / 2f, cy = h * 0.42f;
      float pulso = (float) (0.5 + 0.5 * Math.sin(t * (ligando ? 40 + t * 60 : 30)));
      float base = Math.min(w, h) * (ligando ? 0.16f + 0.08f * easeOut(Math.max(0, (t - 0.75f) / 0.2f)) : 0.2f * (1 - t));
      p.setStyle(Paint.Style.STROKE);
      for (int k = 0; k < 4; k++) {
        float raio = base * (0.55f + k * 0.22f);
        float giro = (ligando ? t * t * 1800 : (1 - t) * 900) * (k % 2 == 0 ? 1 : -1.4f) + k * 37;
        p.setStrokeWidth((k == 0 ? 5 : 2.5f) * d);
        p.setColor(Color.argb((int) ((160 + 95 * pulso) * fade), 255, 30 + k * 15, 20));
        c.save();
        c.rotate(giro, cx, cy);
        c.drawArc(cx - raio, cy - raio, cx + raio, cy + raio, 0, 250 - k * 30, false, p);
        c.drawArc(cx - raio, cy - raio, cx + raio, cy + raio, 280, 50, false, p);
        c.restore();
      }
      p.setStyle(Paint.Style.FILL);
      p.setShader(new RadialGradient(cx, cy, base * 0.5f + 1,
          Color.argb((int) (255 * fade), 255, 220, 210), Color.argb(0, 255, 30, 20), Shader.TileMode.CLAMP));
      c.drawCircle(cx, cy, base * (0.4f + 0.12f * pulso), p);
      p.setShader(null);

      // textos de status, um por vez
      String[] ls = ligando ? LINHAS : LINHAS_FIM;
      p.setTypeface(Typeface.MONOSPACE);
      p.setTextSize(14 * d);
      float inicioTexto = ligando ? 0.12f : 0.05f, passo = ligando ? 0.1f : 0.25f;
      for (int i = 0; i < ls.length; i++) {
        float ti = (t - inicioTexto - i * passo) / 0.05f;
        if (ti <= 0) break;
        String s = ls[i];
        int letras = (int) Math.min(s.length(), s.length() * ti);
        p.setColor(Color.argb((int) (255 * fade), 255, i == ls.length - 1 ? 235 : 90, i == ls.length - 1 ? 225 : 70));
        c.drawText(s.substring(0, letras), 20 * d, h * 0.66f + i * 22 * d, p);
      }

      // título final
      if (ligando && t > 0.8f) {
        float a = Math.min(1, (t - 0.8f) / 0.06f) * fade;
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextSize(30 * d);
        p.setTextAlign(Paint.Align.CENTER);
        p.setLetterSpacing(0.25f);
        p.setColor(Color.argb((int) (255 * a), 255, 40, 30));
        c.drawText("ERA DE ULTRON", cx, h * 0.15f, p);
        p.setTextAlign(Paint.Align.LEFT);
        p.setLetterSpacing(0);
      }

      // glitch: faixas deslocadas e clarões
      if (r.nextFloat() < (ligando ? 0.12f + t * 0.2f : 0.15f)) {
        for (int k = 0; k < 3; k++) {
          float y = r.nextFloat() * h, alt = (4 + r.nextFloat() * 18) * d;
          p.setColor(Color.argb((int) ((60 + r.nextInt(120)) * fade), 255, 20 + r.nextInt(60), 20));
          c.drawRect((r.nextFloat() - 0.5f) * 40 * d, y, w + (r.nextFloat() - 0.5f) * 40 * d, y + alt, p);
        }
      }
      if (ligando && t > 0.78f && t < 0.83f) { // clarão quando a esfera se reconstrói
        p.setColor(Color.argb((int) (200 * (1 - Math.abs(t - 0.805f) / 0.025f)), 255, 200, 190));
        c.drawRect(0, 0, w, h, p);
      }
      postInvalidateOnAnimation();
    }

    private static float easeOut(float x) {
      x = Math.max(0, Math.min(1, x));
      return 1 - (1 - x) * (1 - x);
    }
  }

  // =====================================================================
  // HUD em alerta máximo (fica por cima enquanto o protocolo estiver ativo; não bloqueia toques)
  // =====================================================================
  private static class Alerta extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private final long inicio = SystemClock.uptimeMillis();

    Alerta(Context c) {
      super(c);
      d = c.getResources().getDisplayMetrics().density;
      setClickable(false);
      setFocusable(false);
    }

    @Override
    protected void onDraw(Canvas c) {
      int w = getWidth(), h = getHeight();
      if (w == 0) {
        postInvalidateDelayed(60);
        return;
      }
      float s = (SystemClock.uptimeMillis() - inicio) / 1000f;
      float pulso = (float) (0.5 + 0.5 * Math.sin(s * 3));

      // vinheta vermelha pulsando nas bordas
      p.setStyle(Paint.Style.FILL);
      p.setShader(new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.75f,
          new int[]{Color.TRANSPARENT, Color.TRANSPARENT, Color.argb((int) (60 + 60 * pulso), 255, 0, 0)},
          new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
      c.drawRect(0, 0, w, h, p);
      p.setShader(null);

      // linha de varredura descendo
      float y = (s * 0.25f % 1f) * h;
      p.setShader(new android.graphics.LinearGradient(0, y - 40 * d, 0, y, Color.TRANSPARENT,
          Color.argb(70, 255, 40, 30), Shader.TileMode.CLAMP));
      c.drawRect(0, y - 40 * d, w, y, p);
      p.setShader(null);
      p.setColor(Color.argb(140, 255, 60, 40));
      c.drawRect(0, y, w, y + 1.5f * d, p);

      // cantos piscando
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeWidth(3 * d);
      p.setColor(Color.argb((int) (120 + 135 * pulso), 255, 30, 20));
      float m = 10 * d, l = 28 * d;
      float top = 30 * d, base = h - 52 * d; // longe da barra de status e dos botões
      c.drawLine(m, top, m + l, top, p);
      c.drawLine(m, top, m, top + l, p);
      c.drawLine(w - m, top, w - m - l, top, p);
      c.drawLine(w - m, top, w - m, top + l, p);
      c.drawLine(m, base, m + l, base, p);
      c.drawLine(m, base, m, base - l, p);
      c.drawLine(w - m, base, w - m - l, base, p);
      c.drawLine(w - m, base, w - m, base - l, p);

      // nível de ameaça
      p.setStyle(Paint.Style.FILL);
      p.setTypeface(Typeface.MONOSPACE);
      p.setTextSize(10 * d);
      p.setTextAlign(Paint.Align.CENTER);
      p.setColor(Color.argb((int) (150 + 105 * pulso), 255, 50, 35));
      c.drawText("ERA DE ULTRON  //  NÍVEL DE AMEAÇA: MÁXIMO", w / 2f, top + 4 * d, p);
      p.setTextAlign(Paint.Align.LEFT);
      postInvalidateDelayed(50);
    }
  }
}
