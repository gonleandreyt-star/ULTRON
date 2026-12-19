package com.ultron.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.View;

import java.util.List;
import java.util.Locale;

// Painel de dados no estilo HUD (vermelho, linhas finas, animado): aparece embaixo da fala do ULTRON.
// BARRAS: medidores horizontais (status do traje). LINHA: evolução no tempo (simulações "e se").
public class Grafico extends View {
  static final int BARRAS = 0, LINHA = 1;

  /** O que desenhar. */
  static class Dados {
    String titulo = "";
    int tipo = BARRAS;
    String[] rotulos = new String[0];
    float[] valores = new float[0];   // BARRAS: 0..1 ; LINHA: valor real
    String[] textos = new String[0];  // texto à direita de cada barra (opcional)
    boolean[] alerta = new boolean[0]; // barra em alerta pisca
  }

  /** Dados que aparecem junto com a próxima fala do ULTRON. */
  static volatile Dados pendente;

  private final Dados d;
  private final Paint linha = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint cheio = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint letra = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final long inicio = SystemClock.uptimeMillis();
  private final float den;

  Grafico(Context c, Dados dados) {
    super(c);
    d = dados;
    den = c.getResources().getDisplayMetrics().density;
    linha.setStyle(Paint.Style.STROKE);
    linha.setStrokeWidth(1.2f * den);
    letra.setTypeface(Tela.MONO);
    letra.setTextSize(11 * den);
    setContentDescription(dados.titulo);
  }

  @Override
  protected void onMeasure(int w, int h) {
    int largura = MeasureSpec.getSize(w);
    int altura = d.tipo == BARRAS ? (int) ((34 + d.rotulos.length * 30) * den) : (int) (200 * den);
    setMeasuredDimension(largura, altura);
  }

  @Override
  protected void onDraw(Canvas cv) {
    float t = Math.min(1f, (SystemClock.uptimeMillis() - inicio) / 900f); // entrada animada
    float suave = 1f - (1f - t) * (1f - t) * (1f - t);
    float w = getWidth(), m = 10 * den;
    // moldura com cantos
    linha.setColor(Color.argb(90, 255, 59, 48));
    linha.setPathEffect(null);
    float k = 10 * den;
    cantos(cv, 1, 1, w - 1, getHeight() - 1, k);
    letra.setColor(Tela.R_CLARO);
    letra.setTextSize(11 * den);
    letra.setLetterSpacing(0.15f);
    cv.drawText(d.titulo.toUpperCase(Tela.BR), m, 18 * den, letra);
    letra.setLetterSpacing(0f);
    if (d.tipo == BARRAS) barras(cv, w, m, suave);
    else linhaTempo(cv, w, m, suave);
    if (t < 1f || temAlerta()) postInvalidateOnAnimation();
  }

  private boolean temAlerta() {
    for (boolean a : d.alerta) if (a) return true;
    return false;
  }

  private void barras(Canvas cv, float w, float m, float suave) {
    float y = 34 * den;
    float inicioBarra = m + 92 * den, fimBarra = w - m - 70 * den;
    boolean pisca = (SystemClock.uptimeMillis() / 450) % 2 == 0;
    for (int i = 0; i < d.rotulos.length; i++) {
      boolean al = i < d.alerta.length && d.alerta[i];
      int cor = al ? (pisca ? Color.rgb(255, 200, 60) : Color.rgb(255, 120, 40)) : Tela.R_VIVO;
      letra.setColor(Tela.R_SUAVE);
      letra.setTextSize(10.5f * den);
      cv.drawText(d.rotulos[i].toUpperCase(Tela.BR), m, y + 12 * den, letra);
      // trilho segmentado
      linha.setColor(Color.argb(60, 255, 59, 48));
      linha.setPathEffect(new DashPathEffect(new float[]{3 * den, 2 * den}, 0));
      cv.drawLine(inicioBarra, y + 8 * den, fimBarra, y + 8 * den, linha);
      linha.setPathEffect(null);
      float v = Math.max(0f, Math.min(1f, d.valores[i])) * suave;
      cheio.setColor(cor);
      cheio.setAlpha(210);
      cv.drawRect(inicioBarra, y + 4 * den, inicioBarra + (fimBarra - inicioBarra) * v, y + 12 * den, cheio);
      cheio.setAlpha(255);
      cv.drawRect(inicioBarra + (fimBarra - inicioBarra) * v - 2 * den, y + 1 * den,
          inicioBarra + (fimBarra - inicioBarra) * v, y + 15 * den, cheio);
      letra.setColor(al ? cor : Tela.R_BRANCO);
      letra.setTextSize(12 * den);
      String txt = i < d.textos.length ? d.textos[i] : Math.round(d.valores[i] * 100) + "%";
      cv.drawText(txt, fimBarra + 8 * den, y + 13 * den, letra);
      y += 30 * den;
    }
  }

  private void linhaTempo(Canvas cv, float w, float m, float suave) {
    int n = d.valores.length;
    if (n < 2) return;
    float topo = 32 * den, base = getHeight() - 30 * den, esq = m + 44 * den, dir = w - m;
    float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
    for (float v : d.valores) {
      min = Math.min(min, v);
      max = Math.max(max, v);
    }
    if (min > 0) min = 0;
    if (max - min < 1e-6f) max = min + 1;
    // grade
    linha.setColor(Color.argb(45, 255, 59, 48));
    letra.setColor(Tela.R_SUAVE);
    letra.setTextSize(9.5f * den);
    for (int g = 0; g <= 3; g++) {
      float yy = base - (base - topo) * g / 3f;
      cv.drawLine(esq, yy, dir, yy, linha);
      cv.drawText(curto(min + (max - min) * g / 3f), m, yy + 3 * den, letra);
    }
    // curva desenhada até onde a animação chegou
    Path p = new Path();
    Path area = new Path();
    int ate = Math.max(1, Math.round((n - 1) * suave));
    for (int i = 0; i <= ate; i++) {
      float x = esq + (dir - esq) * i / (n - 1f);
      float y = base - (base - topo) * (d.valores[i] - min) / (max - min);
      if (i == 0) {
        p.moveTo(x, y);
        area.moveTo(x, base);
      }
      p.lineTo(x, y);
      area.lineTo(x, y);
      if (i == ate) area.lineTo(x, base);
    }
    area.close();
    cheio.setColor(Color.argb(40, 255, 59, 48));
    cv.drawPath(area, cheio);
    linha.setColor(Tela.R_VIVO);
    linha.setStrokeWidth(2f * den);
    cv.drawPath(p, linha);
    linha.setStrokeWidth(1.2f * den);
    // pontos e rótulos (no máximo 6 rótulos para caber)
    int passo = Math.max(1, (int) Math.ceil(n / 6f));
    letra.setTextSize(9.5f * den);
    for (int i = 0; i <= ate; i++) {
      float x = esq + (dir - esq) * i / (n - 1f);
      float y = base - (base - topo) * (d.valores[i] - min) / (max - min);
      cheio.setColor(Tela.R_VIVO);
      cv.drawCircle(x, y, 2.6f * den, cheio);
      if (i % passo == 0 || i == n - 1) {
        letra.setColor(Tela.R_SUAVE);
        String r = i < d.rotulos.length ? d.rotulos[i] : "";
        float lw = letra.measureText(r);
        cv.drawText(r, Math.max(esq - lw / 2, Math.min(dir - lw, x - lw / 2)), base + 16 * den, letra);
      }
    }
    // valor final em destaque
    if (ate == n - 1) {
      letra.setColor(Tela.R_BRANCO);
      letra.setTextSize(12 * den);
      String f = curto(d.valores[n - 1]);
      cv.drawText(f, dir - letra.measureText(f), topo - 4 * den, letra);
    }
  }

  private static String curto(float v) {
    float a = Math.abs(v);
    if (a >= 1_000_000) return String.format(Locale.ROOT, "%.1fM", v / 1_000_000f);
    if (a >= 10_000) return String.format(Locale.ROOT, "%.0fk", v / 1000f);
    if (a >= 1000) return String.format(Locale.ROOT, "%.1fk", v / 1000f);
    if (a >= 100 || v == Math.round(v)) return String.valueOf(Math.round(v));
    return String.format(Locale.ROOT, "%.1f", v);
  }

  private void cantos(Canvas cv, float l, float t, float r, float b, float k) {
    cv.drawLine(l, t, l + k, t, linha);
    cv.drawLine(l, t, l, t + k, linha);
    cv.drawLine(r, t, r - k, t, linha);
    cv.drawLine(r, t, r, t + k, linha);
    cv.drawLine(l, b, l + k, b, linha);
    cv.drawLine(l, b, l, b - k, linha);
    cv.drawLine(r, b, r - k, b, linha);
    cv.drawLine(r, b, r, b - k, linha);
  }

  /** "Rótulo:valor; rótulo:valor" vira uma linha do tempo. */
  static Dados deTexto(String titulo, String pares) {
    Dados d = new Dados();
    d.titulo = titulo;
    d.tipo = LINHA;
    String[] ps = pares.split(";");
    List<String> rot = new java.util.ArrayList<>();
    List<Float> val = new java.util.ArrayList<>();
    for (String p : ps) {
      int i = p.lastIndexOf(':');
      if (i <= 0) continue;
      try {
        String num = p.substring(i + 1).trim().replace("R$", "").replace(" ", "");
        if (num.contains(",")) num = num.replace(".", "").replace(",", "."); // 1.234,56 -> 1234.56
        val.add(Float.parseFloat(num.replaceAll("[^0-9.\\-]", "")));
        rot.add(p.substring(0, i).trim());
      } catch (Exception ignorado) {
        // ponto inválido
      }
      if (val.size() >= 24) break;
    }
    d.rotulos = rot.toArray(new String[0]);
    d.valores = new float[val.size()];
    for (int i = 0; i < val.size(); i++) d.valores[i] = val.get(i);
    return d;
  }
}
