package com.ultron.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

// A cara do ULTRON: HUD limpo. Hora e status no topo, o nome que acende letra por letra, o holograma no centro,
// o estado numa pílula, a fala dele em legenda (digitando) e a caixa de comando com o microfone.
public class Tela {
  static final int CIANO = Color.parseColor("#4FD8FF"), AZUL = Color.parseColor("#1D9FD6"),
      FUNDO = Color.parseColor("#030912"), PAINEL = Color.parseColor("#0A1626"), BORDA = Color.parseColor("#1B3A57"),
      TEXTO = Color.parseColor("#E6F6FF"), APAGADO = Color.parseColor("#6F93AA"), VERMELHO = Color.parseColor("#FF5A4F"),
      BOBINA = Color.parseColor("#0E2A44"), USUARIO = Color.parseColor("#12324D"), CLARO = Color.parseColor("#BFF1FF");
  static final Typeface CONDENSADA = Typeface.create("sans-serif-condensed", Typeface.BOLD);
  static final Typeface MONO = Typeface.MONOSPACE;
  static final Locale BR = new Locale("pt", "BR");
  // a paleta do HUD novo (fixa: não passa pela troca de cores do transformar)
  static final int R_VIVO = Color.rgb(255, 59, 48), R_CLARO = Color.rgb(255, 157, 147), R_SUAVE = Color.rgb(217, 136, 128),
      R_BRANCO = Color.rgb(255, 241, 239), R_ROSA = Color.rgb(255, 208, 204);

  final LinearLayout raiz;
  final Reator reator;
  final EditText campo;
  private final MainActivity a;
  private final TextView status, fala, voce, nome, hora, data, energia;
  private final ScrollView rolagem;
  private final FrameLayout extra; // painéis de dados (status, gráficos) embaixo da fala
  private final Handler ui = new Handler(Looper.getMainLooper());
  private long climaEm = 0;
  private String clima = "";
  // legenda digitando
  private String falaCheia = "";
  private int falaLetras = 0;
  private boolean falaErro = false, cursorAceso = true;

  Tela(MainActivity a) {
    this.a = a;
    raiz = new LinearLayout(a);
    raiz.setOrientation(LinearLayout.VERTICAL);
    raiz.setBackground(new Vinheta());
    raiz.setPadding(dp(22), dp(14), dp(18), dp(16));

    // ---- topo: hora e data | online, bateria e clima | ⚙
    LinearLayout topo = linha();
    LinearLayout esq = coluna();
    hora = texto("--:--", 22, R_BRANCO, MONO);
    data = texto("", 11, R_SUAVE, MONO);
    data.setLetterSpacing(0.15f);
    esq.addView(hora);
    esq.addView(data);
    topo.addView(esq, new LinearLayout.LayoutParams(0, -2, 1));
    LinearLayout dir = coluna();
    dir.setGravity(Gravity.END);
    TextView online = texto("● ONLINE", 11, R_CLARO, MONO);
    online.setLetterSpacing(0.15f);
    online.setPadding(dp(10), dp(3), dp(10), dp(3));
    online.setBackground(caixa(Color.TRANSPARENT, 12, Color.argb(110, 255, 59, 48)));
    dir.addView(online);
    energia = texto("", 11, R_SUAVE, MONO);
    energia.setPadding(0, dp(5), 0, 0);
    dir.addView(energia);
    topo.addView(dir);
    topo.addView(icone("⚙", v -> a.pedirChave()));
    raiz.addView(topo);

    raiz.addView(new View(a), new LinearLayout.LayoutParams(-1, 0, 1)); // respiro de cima

    // ---- o nome, com a assinatura embaixo
    nome = new TextView(a);
    nome.setTextSize(34);
    nome.setTypeface(CONDENSADA);
    nome.setLetterSpacing(0.2f);
    nome.setGravity(Gravity.CENTER);
    nome.setTextColor(R_BRANCO);
    nome.setShadowLayer(dp(9), 0, 0, Color.argb(115, 255, 59, 48));
    nome.setContentDescription("ULTRON");
    nome.setText(nomeAceso(10f));
    raiz.addView(nome, new LinearLayout.LayoutParams(-1, -2));
    LinearLayout assinatura = linha();
    assinatura.setGravity(Gravity.CENTER);
    assinatura.addView(traco(64, 1, Color.argb(90, 255, 59, 48)));
    assinatura.addView(traco(22, 2, R_VIVO));
    assinatura.addView(traco(64, 1, Color.argb(90, 255, 59, 48)));
    LinearLayout.LayoutParams la = new LinearLayout.LayoutParams(-1, -2);
    la.topMargin = dp(8);
    raiz.addView(assinatura, la);

    // ---- holograma
    reator = new Reator(a);
    reator.setOnClickListener(v -> a.ouvir());
    reator.setContentDescription("Falar com o ULTRON");
    LinearLayout.LayoutParams lr = new LinearLayout.LayoutParams(-1, dp(320));
    lr.topMargin = dp(6);
    raiz.addView(reator, lr);

    // ---- estado em pílula
    status = texto("", 11, R_ROSA, MONO);
    status.setLetterSpacing(0.2f);
    status.setGravity(Gravity.CENTER);
    status.setSingleLine(true);
    status.setEllipsize(android.text.TextUtils.TruncateAt.END);
    status.setPadding(dp(14), dp(5), dp(14), dp(5));
    status.setBackground(caixa(Color.argb(16, 255, 59, 48), 14, Color.argb(90, 255, 59, 48)));
    LinearLayout.LayoutParams ls = new LinearLayout.LayoutParams(-2, -2);
    ls.gravity = Gravity.CENTER_HORIZONTAL;
    raiz.addView(status, ls);

    // ---- a legenda: o que você disse (pequeno) e a fala dele (grande, digitando)
    rolagem = new ScrollView(a);
    rolagem.setVerticalScrollBarEnabled(false);
    LinearLayout legenda = coluna();
    legenda.setGravity(Gravity.CENTER_HORIZONTAL);
    voce = texto("", 13, R_SUAVE, Typeface.DEFAULT);
    voce.setGravity(Gravity.CENTER);
    voce.setPadding(dp(8), 0, dp(8), dp(6));
    legenda.addView(voce, new LinearLayout.LayoutParams(-1, -2));
    fala = texto("", 21, R_BRANCO, Typeface.DEFAULT);
    fala.setGravity(Gravity.CENTER);
    fala.setLineSpacing(0, 1.15f);
    fala.setPadding(dp(8), 0, dp(8), 0);
    fala.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    legenda.addView(fala, new LinearLayout.LayoutParams(-1, -2));
    extra = new FrameLayout(a);
    LinearLayout.LayoutParams le = new LinearLayout.LayoutParams(-1, -2);
    le.topMargin = dp(14);
    legenda.addView(extra, le);
    rolagem.addView(legenda);
    LinearLayout.LayoutParams lf = new LinearLayout.LayoutParams(-1, 0, 2.2f);
    lf.topMargin = dp(18);
    raiz.addView(rolagem, lf);

    // ---- caixa de comando e microfone
    LinearLayout barra = linha();
    barra.setPadding(0, dp(10), 0, 0);
    campo = new EditText(a);
    campo.setHint("Fale ou digite um comando…");
    campo.setHintTextColor(Color.argb(150, 224, 122, 114));
    campo.setTextColor(R_BRANCO);
    campo.setTextSize(15);
    campo.setTypeface(MONO);
    campo.setSingleLine(true);
    campo.setImeOptions(EditorInfo.IME_ACTION_SEND);
    campo.setPadding(dp(18), 0, dp(18), 0);
    campo.setBackground(caixa(Color.argb(13, 255, 59, 48), 25, Color.argb(90, 255, 59, 48)));
    campo.setOnEditorActionListener((v, acao, ev) -> {
      a.enviarCampo();
      return true;
    });
    barra.addView(campo, new LinearLayout.LayoutParams(0, dp(50), 1));
    final Microfone mic = new Microfone(a, reator);
    mic.setContentDescription("Falar com o ULTRON");
    mic.setOnClickListener(v -> {
      if (campo.getText().toString().trim().isEmpty()) a.ouvir();
      else a.enviarCampo();
    });
    campo.addTextChangedListener(new android.text.TextWatcher() {
      @Override
      public void beforeTextChanged(CharSequence s, int i, int c, int d) {
      }

      @Override
      public void onTextChanged(CharSequence s, int i, int c, int d) {
      }

      @Override
      public void afterTextChanged(android.text.Editable s) {
        mic.enviar(s.toString().trim().length() > 0);
      }
    });
    LinearLayout.LayoutParams lm = new LinearLayout.LayoutParams(dp(62), dp(62));
    lm.leftMargin = dp(4);
    barra.addView(mic, lm);
    raiz.addView(barra);

    tique();
    piscarCursor();
    acenderNome();
  }

  // ---------- usado pela tela principal ----------
  /** Mostra um painel (gráfico, status) embaixo da fala até a próxima pergunta. */
  void mostrarExtra(View v) {
    extra.removeAllViews();
    extra.addView(v, new FrameLayout.LayoutParams(-1, -2));
    v.setAlpha(0f);
    v.animate().alpha(1f).setDuration(400).start();
  }

  void balao(String texto, boolean usuario, boolean erro) {
    if (usuario) {
      extra.removeAllViews();
      voce.setText("› " + texto);
      falaCheia = "";
      falaLetras = 0;
      mostrarFala();
      return;
    }
    falaCheia = texto;
    falaErro = erro;
    falaLetras = 0;
    ui.removeCallbacks(digitar);
    if (animacoesDesligadas()) falaLetras = texto.length();
    ui.post(digitar);
    rolagem.post(() -> rolagem.scrollTo(0, 0));
  }

  void status(String t) {
    status.setText("● " + t.toUpperCase(BR));
  }

  void limpar() {
    extra.removeAllViews();
    voce.setText("");
    falaCheia = "";
    falaLetras = 0;
    mostrarFala();
  }

  // ---------- a legenda digitando ----------
  private final Runnable digitar = new Runnable() {
    @Override
    public void run() {
      if (falaLetras >= falaCheia.length()) {
        mostrarFala();
        return;
      }
      // respostas longas digitam mais rápido: nunca mais de ~2,5 s
      int passo = Math.max(1, falaCheia.length() / 75);
      falaLetras = Math.min(falaCheia.length(), falaLetras + passo);
      mostrarFala();
      ui.postDelayed(this, 30);
    }
  };

  private void mostrarFala() {
    String parte = falaCheia.substring(0, Math.min(falaLetras, falaCheia.length()));
    SpannableString s = new SpannableString(parte + "▌");
    if (falaErro) s.setSpan(new ForegroundColorSpan(R_CLARO), 0, parte.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    s.setSpan(new ForegroundColorSpan(cursorAceso ? R_VIVO : Color.TRANSPARENT), parte.length(), parte.length() + 1,
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    fala.setText(s);
  }

  private void piscarCursor() {
    if (a.isFinishing()) return;
    cursorAceso = !cursorAceso || animacoesDesligadas();
    if (falaLetras >= falaCheia.length()) mostrarFala();
    ui.postDelayed(this::piscarCursor, 530);
  }

  // ---------- o nome acendendo letra por letra (só ao abrir) ----------
  private long nomeInicio;

  private void acenderNome() {
    if (animacoesDesligadas()) return;
    nomeInicio = SystemClock.uptimeMillis();
    ui.post(new Runnable() {
      @Override
      public void run() {
        float t = (SystemClock.uptimeMillis() - nomeInicio) / 1000f;
        nome.setText(nomeAceso(t));
        if (t < 3.2f) ui.postDelayed(this, 33);
      }
    });
  }

  /** "U.L.T.R.O.N." com os pontos em vermelho; cada letra acende 0,18 s depois da anterior, com uma piscada. */
  private SpannableString nomeAceso(float t) {
    String n = "U.L.T.R.O.N.";
    SpannableString s = new SpannableString(n);
    for (int i = 0; i < n.length(); i++) {
      float x = t - i * 0.18f; // tempo desde que esta letra começou
      float luz = x < 0 ? 0.06f : x < 0.27f ? 0.9f : x < 0.4f ? 0.2f : 1f;
      int base = n.charAt(i) == '.' ? R_VIVO : R_BRANCO;
      int cor = Color.argb(Math.round(255 * luz), Color.red(base), Color.green(base), Color.blue(base));
      s.setSpan(new ForegroundColorSpan(cor), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    return s;
  }

  private boolean animacoesDesligadas() {
    try {
      return android.provider.Settings.Global.getFloat(a.getContentResolver(),
          android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
    } catch (Exception e) {
      return false;
    }
  }

  // ---------- painel: hora, bateria e clima ----------
  private void tique() {
    if (a.isFinishing()) return;
    Date agora = new Date();
    hora.setText(new SimpleDateFormat("HH:mm", BR).format(agora));
    data.setText(new SimpleDateFormat("EEE · d MMM", BR).format(agora).replace(".", "").toUpperCase(BR));
    BatteryManager bm = (BatteryManager) a.getSystemService(Context.BATTERY_SERVICE);
    String bat = "";
    if (bm != null) {
      int n = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
      bat = (bm.isCharging() ? "⚡ " : "") + n + "%";
      energia.setTextColor(n <= 20 && !bm.isCharging() ? R_VIVO : R_SUAVE);
    }
    energia.setText(clima.isEmpty() ? bat : bat + " · " + clima);
    atualizarClima(false);
    ui.postDelayed(this::tique, 10000);
  }

  void atualizarClima(boolean forcar) {
    long agora = System.currentTimeMillis();
    if (!forcar && agora - climaEm < 30 * 60000L) return;
    climaEm = agora;
    String cidade = a.getSharedPreferences("jarvis", Context.MODE_PRIVATE).getString("cidade", null);
    if (cidade == null) {
      clima = "";
      return;
    }
    new Thread(() -> {
      try {
        JSONObject l = new JSONObject(baixar("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pt&format=json&name="
            + URLEncoder.encode(cidade, "UTF-8"))).getJSONArray("results").getJSONObject(0);
        JSONObject c = new JSONObject(baixar("https://api.open-meteo.com/v1/forecast?timezone=auto&current=temperature_2m,weather_code"
            + "&latitude=" + l.getDouble("latitude") + "&longitude=" + l.getDouble("longitude"))).getJSONObject("current");
        long t = Math.round(c.getDouble("temperature_2m"));
        String ceu = ceu(c.getInt("weather_code"));
        ui.post(() -> {
          clima = t + "° " + ceu;
          tique();
        });
      } catch (Exception e) {
        climaEm = System.currentTimeMillis() - 25 * 60000L; // tenta de novo em 5 minutos
        ui.post(() -> clima = "");
      }
    }).start();
  }

  private static String ceu(int c) {
    if (c == 0) return "CÉU LIMPO";
    if (c == 1) return "POUCAS NUVENS";
    if (c <= 3) return "NUBLADO";
    if (c == 45 || c == 48) return "NEBLINA";
    if (c >= 51 && c <= 57) return "GAROA";
    if ((c >= 71 && c <= 77) || c == 85 || c == 86) return "NEVE";
    if (c >= 95) return "TROVOADAS";
    return "CHUVA";
  }

  private static String baixar(String endereco) throws Exception {
    HttpURLConnection c = (HttpURLConnection) new URL(endereco).openConnection();
    c.setConnectTimeout(10000);
    c.setReadTimeout(15000);
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
      String linha;
      while ((linha = br.readLine()) != null) sb.append(linha);
    } finally {
      c.disconnect();
    }
    return sb.toString();
  }

  // ---------- peças ----------
  int dp(float v) {
    return Math.round(v * a.getResources().getDisplayMetrics().density);
  }

  private LinearLayout linha() {
    LinearLayout l = new LinearLayout(a);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private TextView texto(String s, float tamanho, int cor) {
    return texto(s, tamanho, cor, CONDENSADA);
  }

  private TextView texto(String s, float tamanho, int cor, Typeface fonte) {
    TextView t = new TextView(a);
    t.setText(s);
    t.setTextSize(tamanho);
    t.setTextColor(cor);
    t.setTypeface(fonte);
    return t;
  }

  private LinearLayout coluna() {
    LinearLayout l = new LinearLayout(a);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private View traco(int largura, int altura, int cor) {
    View v = new View(a);
    v.setBackgroundColor(cor);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(largura), dp(altura));
    lp.leftMargin = dp(3);
    lp.rightMargin = dp(3);
    v.setLayoutParams(lp);
    return v;
  }

  private GradientDrawable caixa(int cor, int raio, int borda) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(cor);
    g.setCornerRadius(dp(raio));
    if (borda != 0) g.setStroke(dp(1), borda);
    return g;
  }

  private GradientDrawable oval(int cor, int borda) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(cor);
    if (borda != 0) g.setStroke(dp(1.5f), borda);
    return g;
  }

  private TextView icone(String s, View.OnClickListener acao) {
    TextView t = texto(s, 18, R_SUAVE);
    t.setGravity(Gravity.CENTER);
    t.setContentDescription("Configurações");
    t.setOnClickListener(acao);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
    lp.leftMargin = dp(8);
    t.setLayoutParams(lp);
    return t;
  }

}

// ---------- fundo: brilho vermelho suave atrás do holograma, escurecendo nas bordas ----------
class Vinheta extends Drawable {
  private final Paint p = new Paint();

  @Override
  public void draw(Canvas cv) {
    Rect b = getBounds();
    float raio = Math.max(b.width(), b.height()) * 0.62f;
    p.setShader(new RadialGradient(b.exactCenterX(), b.height() * 0.45f, raio,
        new int[]{Color.rgb(43, 6, 6), Color.rgb(18, 2, 2), Color.rgb(7, 1, 1)}, new float[]{0f, 0.55f, 1f},
        Shader.TileMode.CLAMP));
    cv.drawRect(b, p);
  }

  @Override
  public void setAlpha(int alpha) {
  }

  @Override
  public void setColorFilter(ColorFilter filtro) {
  }

  @Override
  public int getOpacity() {
    return PixelFormat.OPAQUE;
  }
}

// ---------- botão do microfone: anel pulsando enquanto ouve; vira "enviar" quando há texto ----------
class Microfone extends View {
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF r = new RectF();
  private final Reator reator;
  private boolean enviar = false;

  Microfone(Context c, Reator reator) {
    super(c);
    this.reator = reator;
    setClickable(true);
    setFocusable(true);
  }

  @Override
  protected void drawableStateChanged() {
    super.drawableStateChanged();
    invalidate(); // escurece ao tocar
  }

  void enviar(boolean sim) {
    if (enviar != sim) {
      enviar = sim;
      setContentDescription(sim ? "Enviar comando" : "Falar com o ULTRON");
      invalidate();
    }
  }

  @Override
  protected void onDraw(Canvas cv) {
    float d = getResources().getDisplayMetrics().density;
    float cx = getWidth() / 2f, cy = getHeight() / 2f, raio = 25 * d;
    boolean ouvindo = reator.estadoAtual() == Reator.OUVINDO;
    if (ouvindo) {
      float fase = (SystemClock.uptimeMillis() % 1600) / 1600f;
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeWidth(2 * d);
      p.setColor(Color.argb(Math.round(180 * (1 - fase)), 255, 59, 48));
      cv.drawCircle(cx, cy, raio * (1 + 0.22f * fase), p);
    }
    p.setStyle(Paint.Style.FILL);
    p.setColor(isPressed() ? Color.rgb(214, 40, 32) : Color.rgb(255, 59, 48));
    cv.drawCircle(cx, cy, raio, p);
    p.setColor(Color.rgb(26, 2, 2));
    p.setStrokeCap(Paint.Cap.ROUND);
    if (enviar) {
      // seta de enviar
      android.graphics.Path s = new android.graphics.Path();
      s.moveTo(cx - 8 * d, cy - 8 * d);
      s.lineTo(cx + 9 * d, cy);
      s.lineTo(cx - 8 * d, cy + 8 * d);
      s.lineTo(cx - 4 * d, cy);
      s.close();
      cv.drawPath(s, p);
    } else {
      // microfone desenhado
      r.set(cx - 3.5f * d, cy - 10 * d, cx + 3.5f * d, cy + 3 * d);
      cv.drawRoundRect(r, 3.5f * d, 3.5f * d, p);
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeWidth(2 * d);
      r.set(cx - 7.5f * d, cy - 5 * d, cx + 7.5f * d, cy + 6.5f * d);
      cv.drawArc(r, 20, 140, false, p);
      cv.drawLine(cx, cy + 6.5f * d, cx, cy + 10 * d, p);
    }
    postInvalidateDelayed(ouvindo ? 16 : 250);
  }
}

