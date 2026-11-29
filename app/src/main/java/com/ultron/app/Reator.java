package com.ultron.app;

import static com.ultron.app.Tela.*;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

import java.util.Calendar;
import java.util.Locale;
import java.util.Random;

// Desenhos do ULTRON: holograma (esfera de dados dentro de um giroscópio), medidores, régua de dias e fundo
// ---------- holograma ----------
public class Reator extends View {
  static final int PARADO = 0, OUVINDO = 1, PENSANDO = 2, FALANDO = 3;
  private static final int VM = Color.rgb(255, 59, 48), VE = Color.rgb(179, 38, 30), CL = Color.rgb(255, 208, 204);
  private static final int ARCOS = 46, SEG = 16, FRAG = 170;
  private static final float[][] ANEIS = {{0f, 0f, 1.25f}, {1.2f, 0.4f, 1.12f}, {0.6f, 1.8f, 1.0f}, {2.1f, 0.9f, 1.36f}};

  private int estado = PARADO;
  private float fala = 0, ang = 0, t = 0;
  private long antes = 0;
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path caminho = new Path();
  private final RectF r = new RectF();
  // arcos: raio, eixo a, eixo b, início, tamanho, velocidade, espessura, cor
  private final float[][] arco = new float[ARCOS][7];
  private final int[] corArco = new int[ARCOS];
  // fragmentos: x, y, z, raio, comprimento, horizontal(1)/vertical(0)
  private final float[][] frag = new float[FRAG][6];
  private final float[] q = new float[3], s = new float[3];
  private float W, H, R;

  Reator(Context c) {
    super(c);
    setClickable(true);
    Random rnd = new Random(7);
    for (int i = 0; i < ARCOS; i++) {
      float[] a = arco[i];
      a[0] = 0.25f + rnd.nextFloat() * 0.57f;
      a[1] = rnd.nextFloat() * 6.28f;
      a[2] = rnd.nextFloat() * 6.28f;
      a[3] = rnd.nextFloat() * 6.28f;
      a[4] = 0.3f + rnd.nextFloat() * 1.9f;
      a[5] = -0.6f + rnd.nextFloat() * 1.2f;
      a[6] = 0.6f + rnd.nextFloat() * 1.6f;
      float k = rnd.nextFloat();
      corArco[i] = k < 0.25f ? CL : k < 0.62f ? VM : VE;
    }
    for (int i = 0; i < FRAG; i++) {
      float u = -1 + 2 * rnd.nextFloat(), th = rnd.nextFloat() * 6.28f, sq = (float) Math.sqrt(1 - u * u);
      float[] f = frag[i];
      f[0] = sq * (float) Math.cos(th);
      f[1] = u;
      f[2] = sq * (float) Math.sin(th);
      f[3] = 0.45f + rnd.nextFloat() * 0.4f;
      f[4] = 3 + rnd.nextFloat() * 8;
      f[5] = rnd.nextBoolean() ? 1 : 0;
    }
  }

  void estado(int e) {
    estado = e;
    invalidate();
  }

  // gira (x,y,z) nos eixos a e b; resultado em s
  private void girar(float x, float y, float z, float a, float b) {
    float ca = (float) Math.cos(a), sa = (float) Math.sin(a), cb = (float) Math.cos(b), sb = (float) Math.sin(b);
    float y2 = y * ca - z * sa, z2 = y * sa + z * ca;
    s[0] = x * cb + z2 * sb;
    s[1] = y2;
    s[2] = -x * sb + z2 * cb;
  }

  // projeta na tela com a rotação geral e uma leve inclinação; resultado em q (x, y, profundidade -1..1)
  private void projetar(float x, float y, float z) {
    float c = (float) Math.cos(ang), sn = (float) Math.sin(ang);
    float X = x * c + z * sn, Z = -x * sn + z * c;
    float Y = y * 0.94f - Z * 0.34f, Z2 = y * 0.34f + Z * 0.94f;
    float k = 1f / (1.9f - Z2 * 0.5f);
    q[0] = W / 2 + X * R * k * 1.6f;
    q[1] = H / 2 + Y * R * k * 1.6f;
    q[2] = Z2;
  }

  private int alfa(float z, float base, float faixa) {
    return Math.max(0, Math.min(255, (int) (255 * (base + faixa * (z + 1) / 2))));
  }

  @Override
  protected void onDraw(Canvas cv) {
    long agora = SystemClock.uptimeMillis();
    float dt = antes == 0 ? 0 : Math.min(0.1f, (agora - antes) / 1000f);
    antes = agora;
    float alvo = estado == FALANDO ? 1f : estado == PENSANDO ? 0.8f : estado == OUVINDO ? 0.45f : 0f;
    fala += (alvo - fala) * Math.min(1f, dt * 5);
    t += dt;
    ang += dt * 0.12f * (1 + fala * 0.6f);
    W = getWidth();
    H = getHeight();
    R = Math.min(W, H) * 0.33f;
    float d = getResources().getDisplayMetrics().density;
    float pul = 1 + fala * 0.05f * (float) Math.sin(t * 6);
    float vel = 0.5f * (1 + fala * 1.2f); // metade da velocidade original

    // brilho de fundo
    p.setStyle(Paint.Style.FILL);
    p.setShader(new RadialGradient(W / 2, H / 2, R * 1.4f, new int[]{Color.argb(60 + (int) (60 * fala), 255, 59, 48),
        Color.argb(0, 255, 59, 48)}, new float[]{0.1f, 1f}, Shader.TileMode.CLAMP));
    cv.drawCircle(W / 2, H / 2, R * 1.4f, p);
    p.setShader(null);

    // anéis do giroscópio, com régua e um ponto de luz em cada um
    p.setStyle(Paint.Style.STROKE);
    for (int i = 0; i < ANEIS.length; i++) {
      float a = ANEIS[i][0], b = ANEIS[i][1], raio = ANEIS[i][2] * pul;
      float sp = t * (0.4f + i * 0.25f) * (i % 2 == 1 ? -1 : 1) * vel;
      float ea = a + sp * 0.3f, eb = b + sp;
      caminho.reset();
      float zm = 0;
      for (int k = 0; k <= 60; k++) {
        double th = k / 60.0 * 6.2832;
        girar((float) Math.cos(th) * raio, (float) Math.sin(th) * raio, 0, ea, eb);
        projetar(s[0], s[1], s[2]);
        zm += q[2];
        if (k == 0) caminho.moveTo(q[0], q[1]);
        else caminho.lineTo(q[0], q[1]);
      }
      p.setColor(i % 2 == 1 ? VE : VM);
      p.setAlpha(alfa(zm / 61, 0.45f, 0.4f));
      p.setStrokeWidth((i == 0 ? 2.4f : 1.5f) * d);
      cv.drawPath(caminho, p);
      p.setColor(CL);
      for (int k = 0; k < 36; k++) {
        double th = k / 36.0 * 6.2832;
        float lg = k % 3 == 0 ? 1.11f : 1.05f;
        girar((float) Math.cos(th) * raio, (float) Math.sin(th) * raio, 0, ea, eb);
        projetar(s[0], s[1], s[2]);
        float x1 = q[0], y1 = q[1], z1 = q[2];
        girar((float) Math.cos(th) * raio * lg, (float) Math.sin(th) * raio * lg, 0, ea, eb);
        projetar(s[0], s[1], s[2]);
        p.setAlpha(alfa(z1, 0.15f, 0.7f));
        p.setStrokeWidth((k % 3 == 0 ? 1.3f : 0.8f) * d);
        cv.drawLine(x1, y1, q[0], q[1], p);
      }
      double tm = t * (1.2f + i * 0.3f) * vel;
      girar((float) Math.cos(tm) * raio, (float) Math.sin(tm) * raio, 0, ea, eb);
      projetar(s[0], s[1], s[2]);
      p.setStyle(Paint.Style.FILL);
      p.setAlpha(alfa(q[2], 0.3f, 0.7f));
      cv.drawCircle(q[0], q[1], 2.6f * d, p);
      p.setStyle(Paint.Style.STROKE);
    }

    // esfera de dados: arcos
    for (int i = 0; i < ARCOS; i++) {
      float[] a = arco[i];
      a[3] += a[5] * dt * 0.3f * (1 + fala * 1.5f);
      caminho.reset();
      float zm = 0;
      for (int k = 0; k <= SEG; k++) {
        double th = a[3] + a[4] * k / SEG;
        girar((float) Math.cos(th) * a[0] * pul, (float) Math.sin(th) * a[0] * pul, 0, a[1], a[2]);
        projetar(s[0], s[1], s[2]);
        zm += q[2];
        if (k == 0) caminho.moveTo(q[0], q[1]);
        else caminho.lineTo(q[0], q[1]);
      }
      p.setColor(corArco[i]);
      p.setAlpha(alfa(zm / (SEG + 1), 0.25f, 0.7f));
      p.setStrokeWidth(a[6] * d);
      cv.drawPath(caminho, p);
    }

    // esfera de dados: fragmentos
    p.setStyle(Paint.Style.FILL);
    for (float[] f : frag) {
      projetar(f[0] * f[3] * pul, f[1] * f[3] * pul, f[2] * f[3] * pul);
      p.setColor(q[2] > 0 ? VM : VE);
      p.setAlpha(alfa(q[2], 0.1f, 0.55f));
      float lgf = f[4] * d * 0.5f;
      if (f[5] == 1) cv.drawRect(q[0], q[1], q[0] + lgf * (0.5f + (q[2] + 1) / 2), q[1] + 1.4f * d, p);
      else cv.drawRect(q[0], q[1], q[0] + 1.4f * d, q[1] + lgf * 0.6f, p);
    }

    // núcleo
    float cx = W / 2, cy = H / 2;
    p.setStyle(Paint.Style.STROKE);
    for (int i = 0; i < 3; i++) {
      float rr = R * (0.09f + i * 0.055f) * pul;
      r.set(cx - rr, cy - rr, cx + rr, cy + rr);
      float giro = (float) Math.toDegrees(ang * (i % 2 == 1 ? 3 : -2) + i);
      p.setColor(i % 2 == 1 ? CL : VM);
      p.setAlpha(220);
      p.setStrokeWidth((i == 0 ? 2.6f : 1.4f) * d);
      cv.drawArc(r, giro, 240, false, p);
    }
    p.setStyle(Paint.Style.FILL);
    float nr = R * 0.05f * (1 + fala * 0.8f);
    p.setShader(new RadialGradient(cx, cy, nr * 1.6f, new int[]{Color.WHITE, VM, Color.argb(0, 255, 59, 48)},
        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
    cv.drawCircle(cx, cy, nr * 1.6f, p);
    p.setShader(null);

    postInvalidateDelayed(estado == PARADO ? 33 : 16);
  }
}

// ---------- medidor circular ----------
class Medidor extends View {
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF r = new RectF();
  private String valor = "--", baixo = "", cima = "";
  private float fracao = 0;
  private int cor = CIANO;

  Medidor(Context c) {
    super(c);
  }

  void mostrar(String valor, String baixo, String cima, float fracao, int cor) {
    this.valor = valor;
    this.baixo = baixo;
    this.cima = cima;
    this.fracao = fracao;
    this.cor = cor;
    invalidate();
  }

  private static String cortar(String s, int n) {
    return s.length() > n ? s.substring(0, n - 1) + "…" : s;
  }

  @Override
  protected void onDraw(Canvas cv) {
    float d = getResources().getDisplayMetrics().density;
    float cx = getWidth() / 2f, cy = getHeight() / 2f, R = Math.min(cx, cy) - 2 * d;
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(d);
    p.setColor(BORDA);
    cv.drawCircle(cx, cy, R, p);
    p.setColor(Color.argb(90, 255, 59, 48));
    for (int i = 0; i < 60; i++) {
      double ang = Math.toRadians(i * 6);
      float r1 = R - 3 * d, r2 = R - (i % 5 == 0 ? 7 : 5) * d;
      cv.drawLine(cx + (float) Math.cos(ang) * r1, cy + (float) Math.sin(ang) * r1,
          cx + (float) Math.cos(ang) * r2, cy + (float) Math.sin(ang) * r2, p);
    }
    p.setStrokeWidth(3.5f * d);
    p.setColor(cor);
    p.setStrokeCap(Paint.Cap.ROUND);
    r.set(cx - R + 10 * d, cy - R + 10 * d, cx + R - 10 * d, cy + R - 10 * d);
    cv.drawArc(r, -90, 360 * fracao, false, p);
    p.setStrokeCap(Paint.Cap.BUTT);

    p.setStyle(Paint.Style.FILL);
    p.setTextAlign(Paint.Align.CENTER);
    p.setTypeface(CONDENSADA);
    p.setColor(TEXTO);
    p.setTextSize(R * 0.42f);
    cv.drawText(valor, cx, cy + R * 0.14f, p);
    p.setTextSize(Math.max(R * 0.17f, 8 * d));
    p.setColor(cor);
    cv.drawText(cortar(cima, 12), cx, cy - R * 0.34f, p);
    p.setColor(APAGADO);
    cv.drawText(cortar(baixo, 13), cx, cy + R * 0.46f, p);
  }
}

// ---------- régua do topo: os dias do mês, com hoje marcado ----------
class Regua extends View {
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

  Regua(Context c) {
    super(c);
  }

  @Override
  protected void onDraw(Canvas cv) {
    float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
    Calendar k = Calendar.getInstance();
    int hoje = k.get(Calendar.DAY_OF_MONTH), dias = k.getActualMaximum(Calendar.DAY_OF_MONTH);
    // no celular em pé cabem menos números: mostra uma janela em volta de hoje
    int cabem = Math.max(7, Math.min(dias, (int) (w / (22 * d))));
    int ini = Math.max(1, Math.min(hoje - cabem / 2, dias - cabem + 1));
    p.setTextSize(Math.min(h * 0.62f, 11 * d));
    p.setTypeface(CONDENSADA);
    p.setTextAlign(Paint.Align.CENTER);
    p.setStrokeWidth(d);
    p.setColor(Color.argb(110, 255, 59, 48));
    cv.drawLine(0, h - d, w, h - d, p);
    for (int i = 0; i < cabem; i++) {
      int dia = ini + i;
      float x = w * (i + 0.5f) / cabem;
      if (dia == hoje) {
        p.setColor(CIANO);
        cv.drawRect(x - 11 * d, 0, x + 11 * d, h - 2 * d, p);
        p.setColor(FUNDO);
      } else {
        p.setColor(APAGADO);
      }
      cv.drawText(String.format(Locale.ROOT, "%02d", dia), x, h * 0.66f, p);
    }
  }
}

// ---------- fundo quadriculado ----------
class Fundo extends Drawable {
  private final Paint p = new Paint();
  private final int passo;

  Fundo(int passo) {
    this.passo = Math.max(passo, 8);
  }

  @Override
  public void draw(Canvas cv) {
    Rect b = getBounds();
    p.setShader(new RadialGradient(b.exactCenterX(), b.height() * 0.3f, Math.max(b.width(), b.height()) * 0.8f,
        Color.parseColor("#2A0808"), FUNDO, Shader.TileMode.CLAMP));
    cv.drawRect(b, p);
    p.setShader(null);
    p.setColor(Color.argb(14, 255, 59, 48));
    p.setStrokeWidth(1);
    for (int x = b.left; x < b.right; x += passo) cv.drawLine(x, b.top, x, b.bottom, p);
    for (int y = b.top; y < b.bottom; y += passo) cv.drawLine(b.left, y, b.right, y, p);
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
