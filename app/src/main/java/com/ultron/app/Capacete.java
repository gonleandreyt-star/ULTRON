package com.ultron.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// CAPACETE DO HOMEM DE FERRO: a câmera vira um HUD ao vivo. A cada poucos segundos o ULTRON olha a cena e marca
// na tela o que encontra: objetos, textos (já traduzidos), preços estimados, placas e perigos (piscando).
// "Modo capacete", "ativa o capacete", "escaneia o ambiente", "capacete tradução", "capacete preço", "capacete perigo".
// Tocar na tela: ele fala o resumo da cena. Botão ✕ fecha. Não identifica pessoas pelo rosto.
public class Capacete extends Activity {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern ABRIR = Pattern.compile(U + "(?:modo capacete|ativa (?:o )?(?:modo )?capacete|liga (?:o )?(?:modo )?capacete|"
      + "abre (?:o )?capacete|capacete|escaneia (?:tudo|o ambiente|a sala|o lugar)|modo hud|hud da camera)"
      + "(?: (?:de |da |do |no |modo |em modo )?(traducao|traduz|preco|precos|perigo|perigos|texto|textos|narrador|narrando|narra|guia))?[.!]*$");
  private static final String[] MODELOS = {"gemini-3.1-flash-lite", "gemini-2.5-flash"};
  private static final long INTERVALO = 4000;

  private TextureView imagem;
  private Hud hud;
  private TextView legenda;
  private CameraDevice camera;
  private CameraCaptureSession sessao;
  private HandlerThread fioCamera;
  private Handler camHandler;
  private final Handler ui = new Handler();
  private volatile boolean analisando = false;
  private volatile boolean aberto = false;
  private long pausaAte = 0;
  private String modo = "";
  private String resumo = "";

  /** "modo capacete" etc.: abre a tela do capacete. */
  static String comando(Context c, String fala) {
    Matcher m = ABRIR.matcher(Abridor.normalizar(fala.trim()));
    if (!m.find()) return null;
    String modo = m.group(1) == null ? "" : m.group(1).startsWith("narr") || m.group(1).equals("guia") ? "narrador"
        : m.group(1).startsWith("trad") || m.group(1).startsWith("text") ? "traducao"
        : m.group(1).startsWith("prec") ? "preco" : "perigo";
    Intent i = new Intent(c, Capacete.class).putExtra("modo", modo).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    c.startActivity(i);
    if (modo.equals("narrador")) return "Capacete online, modo narrador. Vou descrevendo o que aparecer e aviso de qualquer perigo.";
    return modo.isEmpty() ? "Capacete online, chefe. Aponte para o que quiser analisar."
        : "Capacete online, modo " + (modo.equals("traducao") ? "tradução" : modo.equals("preco") ? "preço" : "perigo") + ".";
  }

  @Override
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
    modo = getIntent().getStringExtra("modo") == null ? "" : getIntent().getStringExtra("modo");
    float den = getResources().getDisplayMetrics().density;
    int larg = getResources().getDisplayMetrics().widthPixels;
    int alt = Math.round(larg * 16f / 9f); // a imagem da câmera em pé é 9:16
    FrameLayout raiz = new FrameLayout(this);
    raiz.setBackgroundColor(Color.BLACK);
    imagem = new TextureView(this);
    hud = new Hud(this);
    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(larg, alt, Gravity.CENTER);
    raiz.addView(imagem, lp);
    raiz.addView(hud, new FrameLayout.LayoutParams(larg, alt, Gravity.CENTER));
    legenda = new TextView(this);
    legenda.setTextColor(Color.rgb(255, 210, 205));
    legenda.setTextSize(15);
    legenda.setTypeface(Tela.MONO);
    legenda.setBackgroundColor(Color.argb(150, 20, 0, 0));
    int p = Math.round(12 * den);
    legenda.setPadding(p, p, p, p);
    legenda.setText("INICIANDO SENSORES…");
    FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
    ll.setMargins(p, p, p, Math.round(28 * den));
    raiz.addView(legenda, ll);
    TextView fechar = new TextView(this);
    fechar.setText("✕");
    fechar.setTextColor(Color.rgb(255, 80, 70));
    fechar.setTextSize(26);
    fechar.setPadding(p, p, p, p);
    fechar.setOnClickListener(v -> finish());
    FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
    fl.setMargins(0, Math.round(24 * den), Math.round(8 * den), 0);
    raiz.addView(fechar, fl);
    hud.setOnClickListener(v -> {
      if (!resumo.isEmpty()) Proativo.dizer(this, resumo, () -> { });
    });
    setContentView(raiz);
  }

  @Override
  protected void onResume() {
    super.onResume();
    aberto = true;
    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[]{Manifest.permission.CAMERA}, 77);
      return;
    }
    iniciar();
  }

  @Override
  public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
    if (req == 77 && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) iniciar();
    else {
      legenda.setText("SEM PERMISSÃO DA CÂMERA.");
      ui.postDelayed(this::finish, 1500);
    }
  }

  @Override
  protected void onPause() {
    aberto = false;
    fecharCamera();
    super.onPause();
  }

  private void iniciar() {
    fioCamera = new HandlerThread("capacete");
    fioCamera.start();
    camHandler = new Handler(fioCamera.getLooper());
    if (imagem.isAvailable()) abrirCamera();
    else imagem.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
      @Override
      public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) {
        abrirCamera();
      }

      @Override
      public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {
      }

      @Override
      public boolean onSurfaceTextureDestroyed(SurfaceTexture s) {
        return true;
      }

      @Override
      public void onSurfaceTextureUpdated(SurfaceTexture s) {
      }
    });
    ui.postDelayed(this::ciclo, 1500);
  }

  @SuppressWarnings("MissingPermission")
  private void abrirCamera() {
    try {
      CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
      String id = null;
      for (String c : cm.getCameraIdList()) {
        Integer lado = cm.getCameraCharacteristics(c).get(CameraCharacteristics.LENS_FACING);
        if (lado != null && lado == CameraCharacteristics.LENS_FACING_BACK) {
          id = c;
          break;
        }
      }
      if (id == null) id = cm.getCameraIdList()[0];
      StreamConfigurationMap mapa = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
      Size tamanho = new Size(1280, 720);
      if (mapa != null) {
        Size melhor = null;
        for (Size s : mapa.getOutputSizes(SurfaceTexture.class)) {
          if (Math.abs(s.getWidth() * 9 - s.getHeight() * 16) > s.getWidth() / 10) continue; // só 16:9
          if (s.getWidth() > 1920) continue;
          if (melhor == null || s.getWidth() > melhor.getWidth()) melhor = s;
        }
        if (melhor != null) tamanho = melhor;
      }
      final Size t = tamanho;
      cm.openCamera(id, new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice d) {
          camera = d;
          try {
            SurfaceTexture st = imagem.getSurfaceTexture();
            st.setDefaultBufferSize(t.getWidth(), t.getHeight());
            Surface s = new Surface(st);
            final CaptureRequest.Builder pedido = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            pedido.addTarget(s);
            pedido.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            d.createCaptureSession(Collections.singletonList(s), new CameraCaptureSession.StateCallback() {
              @Override
              public void onConfigured(CameraCaptureSession cs) {
                sessao = cs;
                try {
                  cs.setRepeatingRequest(pedido.build(), null, camHandler);
                  ui.post(() -> legenda.setText("SENSORES ONLINE. ESCANEANDO…"));
                } catch (Exception e) {
                  falhou(e);
                }
              }

              @Override
              public void onConfigureFailed(CameraCaptureSession cs) {
                falhou(new Exception("sessão da câmera"));
              }
            }, camHandler);
          } catch (Exception e) {
            falhou(e);
          }
        }

        @Override
        public void onDisconnected(CameraDevice d) {
          d.close();
        }

        @Override
        public void onError(CameraDevice d, int erro) {
          d.close();
          falhou(new Exception("câmera ocupada (" + erro + ")"));
        }
      }, camHandler);
    } catch (Exception e) {
      falhou(e);
    }
  }

  private void falhou(Exception e) {
    ui.post(() -> legenda.setText("FALHA NOS SENSORES: " + e.getMessage()));
  }

  private void fecharCamera() {
    try {
      if (sessao != null) sessao.close();
      if (camera != null) camera.close();
    } catch (Exception ignorado) {
      // já fechada
    }
    sessao = null;
    camera = null;
    if (fioCamera != null) fioCamera.quitSafely();
    fioCamera = null;
  }

  // ---------- a cada 4 segundos: foto da cena → Gemini → marcações no HUD ----------
  private void ciclo() {
    if (!aberto) return;
    ui.postDelayed(this::ciclo, INTERVALO);
    if (analisando || camera == null || SystemClock.uptimeMillis() < pausaAte) return;
    Bitmap foto = imagem.getBitmap(540, 960);
    if (foto == null) return;
    analisando = true;
    hud.escaneando = true;
    new Thread(() -> {
      try {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        foto.compress(Bitmap.CompressFormat.JPEG, 70, bo);
        JSONObject r = perguntar(Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP));
        List<Alvo> alvos = new ArrayList<>();
        JSONArray itens = r.optJSONArray("itens");
        if (itens != null) for (int i = 0; i < itens.length() && i < 8; i++) {
          JSONObject o = itens.getJSONObject(i);
          JSONArray cx = o.optJSONArray("caixa");
          if (cx == null || cx.length() < 4) continue;
          Alvo a = new Alvo();
          a.rotulo = o.optString("rotulo", "?").toUpperCase(Locale.ROOT);
          a.info = o.optString("info", "");
          a.alerta = o.optBoolean("alerta", false);
          a.caixa = new RectF((float) cx.getDouble(1) / 1000f, (float) cx.getDouble(0) / 1000f,
              (float) cx.getDouble(3) / 1000f, (float) cx.getDouble(2) / 1000f);
          alvos.add(a);
        }
        String res = r.optString("resumo", "");
        ui.post(() -> {
          hud.alvos = alvos;
          hud.desde = SystemClock.uptimeMillis();
          resumo = res;
          legenda.setText(res.isEmpty() ? "NADA RELEVANTE À VISTA." : res + "\n(toque para ouvir)");
        });
        falarSozinho(alvos, res);
      } catch (Exception e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (msg.contains("429") || msg.toLowerCase(Locale.ROOT).contains("quota")) {
          pausaAte = SystemClock.uptimeMillis() + 20000;
          ui.post(() -> legenda.setText("LIMITE DE ANÁLISES ATINGIDO. RETOMO EM 20 S."));
        } else {
          ui.post(() -> legenda.setText("SEM SINAL COM O CÉREBRO: " + msg));
        }
      } finally {
        analisando = false;
        hud.escaneando = false;
      }
    }).start();
  }

  // ---------- voz automática: perigo novo sempre é falado; no modo narrador, a cena nova também ----------
  private String ultimoPerigo = "";
  private long perigoEm = 0;
  private String ultimaCena = "";
  private volatile boolean falando = false;

  private void falarSozinho(List<Alvo> alvos, String res) {
    long agora = SystemClock.uptimeMillis();
    String frase = null;
    for (Alvo a : alvos) {
      if (!a.alerta) continue;
      String p = a.rotulo.toLowerCase(Locale.ROOT);
      if (!p.equals(ultimoPerigo) || agora - perigoEm > 30000) {
        ultimoPerigo = p;
        perigoEm = agora;
        frase = "Atenção: " + p + (a.info.isEmpty() ? "." : ". " + a.info + ".");
      }
      break;
    }
    if (frase == null && modo.equals("narrador") && !res.isEmpty() && !parecido(res, ultimaCena)) frase = res;
    if (frase == null || falando) return;
    ultimaCena = res;
    falando = true;
    final String dizer = frase;
    ui.post(() -> Proativo.dizer(this, dizer, () -> falando = false));
  }

  /** Cenas quase iguais (mesmas palavras principais) não são repetidas. */
  private static boolean parecido(String a, String b) {
    if (b.isEmpty()) return false;
    java.util.Set<String> pa = new java.util.HashSet<>(), pb = new java.util.HashSet<>();
    for (String w : Abridor.normalizar(a).split("\\W+")) if (w.length() > 3) pa.add(w);
    for (String w : Abridor.normalizar(b).split("\\W+")) if (w.length() > 3) pb.add(w);
    if (pa.isEmpty()) return true;
    int iguais = 0;
    for (String w : pa) if (pb.contains(w)) iguais++;
    return iguais * 10 >= pa.size() * 6;
  }

  private JSONObject perguntar(String jpeg) throws Exception {
    String chave = getSharedPreferences("jarvis", MODE_PRIVATE).getString("chave", "");
    if (chave.isEmpty()) throw new Exception("falta a chave do Gemini");
    String foco = modo.equals("traducao") ? "Foque em TEXTOS: cada texto visível vira um item, rotulo = o texto curto, info = tradução para o português. "
        : modo.equals("preco") ? "Foque em PRODUTOS: info = faixa de preço estimada no Brasil em R$ (diga que é estimativa). "
        : modo.equals("perigo") ? "Foque em PERIGOS e riscos (fogo, fio exposto, degrau, trânsito, objeto quente, piso molhado): alerta = true neles. "
        : "Marque o que for mais útil: objetos principais, textos (traduzidos se não forem em português), placas, produtos "
        + "(com preço estimado), telas, e qualquer perigo (alerta = true). ";
    String prompt = "Você é o HUD do capacete do ULTRON, uma IA no estilo Jarvis. Analise a imagem da câmera. " + foco
        + "Responda SÓ em JSON: {\"resumo\": \"uma frase curta em português, no estilo Jarvis, sobre a cena\", \"itens\": "
        + "[{\"rotulo\": \"nome curto (até 3 palavras)\", \"info\": \"detalhe útil curto (até 8 palavras)\", \"alerta\": false, "
        + "\"caixa\": [ymin, xmin, ymax, xmax]}]}. Caixas em coordenadas de 0 a 1000. No máximo 6 itens, os mais relevantes. "
        + "Nunca identifique pessoas pelo rosto: uma pessoa é só 'PESSOA'.";
    JSONObject corpo = new JSONObject()
        .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
            .put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", "image/jpeg").put("data", jpeg)))
            .put(new JSONObject().put("text", prompt)))))
        .put("generationConfig", new JSONObject().put("maxOutputTokens", 1024).put("responseMimeType", "application/json"));
    Exception ultimo = null;
    for (String m : MODELOS) {
      try {
        HttpURLConnection h = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/" + m
            + ":generateContent").openConnection();
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setConnectTimeout(8000);
        h.setReadTimeout(15000);
        h.setRequestProperty("Content-Type", "application/json");
        h.setRequestProperty("x-goog-api-key", chave);
        try (OutputStream os = h.getOutputStream()) {
          os.write(corpo.toString().getBytes(StandardCharsets.UTF_8));
        }
        int cod = h.getResponseCode();
        String txt = ler(cod >= 300 ? h.getErrorStream() : h.getInputStream());
        if (cod >= 300) throw new Exception(cod + " " + txt);
        JSONObject j = new JSONObject(txt);
        String s = j.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            .getJSONObject(0).getString("text").trim();
        if (s.startsWith("```")) s = s.replaceAll("^```(?:json)?|```$", "").trim();
        return new JSONObject(s);
      } catch (Exception e) {
        ultimo = e;
        if (e.getMessage() != null && (e.getMessage().startsWith("401") || e.getMessage().startsWith("403"))) break;
      }
    }
    throw ultimo;
  }

  private static String ler(InputStream is) throws Exception {
    if (is == null) return "";
    ByteArrayOutputStream bo = new ByteArrayOutputStream();
    byte[] b = new byte[8192];
    int n;
    while ((n = is.read(b)) > 0) bo.write(b, 0, n);
    return bo.toString("UTF-8");
  }

  static class Alvo {
    String rotulo;
    String info;
    boolean alerta;
    RectF caixa; // 0..1
  }

  // ---------- o desenho do HUD (vermelho, cantos, mira, varredura) ----------
  static class Hud extends View {
    volatile List<Alvo> alvos = new ArrayList<>();
    volatile boolean escaneando = false;
    long desde = 0;
    private final Paint traco = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fino = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint letra = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fundo = new Paint();
    private final float den;
    private final long inicio = SystemClock.uptimeMillis();

    Hud(Context c) {
      super(c);
      den = c.getResources().getDisplayMetrics().density;
      traco.setStyle(Paint.Style.STROKE);
      traco.setStrokeWidth(2.2f * den);
      fino.setStyle(Paint.Style.STROKE);
      fino.setStrokeWidth(1f * den);
      fino.setPathEffect(new DashPathEffect(new float[]{6 * den, 5 * den}, 0));
      letra.setTypeface(Tela.MONO);
      letra.setTextSize(11.5f * den);
      fundo.setColor(Color.argb(170, 25, 0, 0));
    }

    @Override
    protected void onDraw(Canvas g) {
      float w = getWidth(), h = getHeight();
      long t = SystemClock.uptimeMillis() - inicio;
      int vermelho = Color.rgb(255, 59, 48);
      // moldura e mira central
      traco.setColor(Color.argb(120, 255, 59, 48));
      float m = 18 * den, k = 34 * den;
      float top = h * 0.18f, base = h * 0.82f;
      cantos(g, m, top, w - m, base, k);
      fino.setColor(Color.argb(90, 255, 80, 70));
      g.drawCircle(w / 2, h / 2, 26 * den, fino);
      g.drawLine(w / 2 - 40 * den, h / 2, w / 2 - 14 * den, h / 2, traco);
      g.drawLine(w / 2 + 14 * den, h / 2, w / 2 + 40 * den, h / 2, traco);
      // linha de varredura
      float y = top + ((t / 6) % (long) (base - top));
      Paint varre = new Paint();
      varre.setColor(Color.argb(escaneando ? 140 : 60, 255, 59, 48));
      varre.setStrokeWidth(1.5f * den);
      g.drawLine(m, y, w - m, y, varre);
      // status
      letra.setColor(vermelho);
      g.drawText(escaneando ? "ANALISANDO…" : "ALVOS: " + alvos.size(), m + 6 * den, top - 10 * den, letra);
      String hora = new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new java.util.Date());
      g.drawText(hora, w - m - letra.measureText(hora) - 6 * den, top - 10 * den, letra);
      // alvos
      float entrada = Math.min(1f, (SystemClock.uptimeMillis() - desde) / 350f);
      for (Alvo a : alvos) {
        boolean pisca = a.alerta && (t / 300) % 2 == 0;
        int cor = a.alerta ? Color.rgb(255, pisca ? 220 : 60, 0) : vermelho;
        RectF r = new RectF(a.caixa.left * w, a.caixa.top * h, a.caixa.right * w, a.caixa.bottom * h);
        float cx = r.centerX(), cy = r.centerY();
        r.set(cx + (r.left - cx) * (1.25f - 0.25f * entrada), cy + (r.top - cy) * (1.25f - 0.25f * entrada),
            cx + (r.right - cx) * (1.25f - 0.25f * entrada), cy + (r.bottom - cy) * (1.25f - 0.25f * entrada));
        traco.setColor(cor);
        cantos(g, r.left, r.top, r.right, r.bottom, Math.min(18 * den, r.width() / 3));
        String l1 = (a.alerta ? "⚠ " : "◆ ") + a.rotulo;
        String l2 = a.info;
        float tw = Math.max(letra.measureText(l1), l2.isEmpty() ? 0 : letra.measureText(l2)) + 12 * den;
        float lx = Math.min(Math.max(r.left, 4 * den), w - tw - 4 * den);
        float ly = r.top - (l2.isEmpty() ? 22 : 38) * den;
        if (ly < 4 * den) ly = r.bottom + 6 * den;
        g.drawRect(lx, ly, lx + tw, ly + (l2.isEmpty() ? 20 : 36) * den, fundo);
        letra.setColor(cor);
        g.drawText(l1, lx + 6 * den, ly + 14 * den, letra);
        if (!l2.isEmpty()) {
          letra.setColor(Color.rgb(255, 210, 205));
          g.drawText(l2, lx + 6 * den, ly + 30 * den, letra);
        }
      }
      postInvalidateOnAnimation();
    }

    private void cantos(Canvas g, float l, float tp, float r, float b, float k) {
      g.drawLine(l, tp, l + k, tp, traco);
      g.drawLine(l, tp, l, tp + k, traco);
      g.drawLine(r, tp, r - k, tp, traco);
      g.drawLine(r, tp, r, tp + k, traco);
      g.drawLine(l, b, l + k, b, traco);
      g.drawLine(l, b, l, b - k, traco);
      g.drawLine(r, b, r - k, b, traco);
      g.drawLine(r, b, r, b - k, traco);
    }
  }
}
