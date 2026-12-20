package com.ultron.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// WI-FI PARA VISITA: "mostra o Wi-Fi para a visita" e aparece um QR code grande na tela. A visita aponta a câmera
// e conecta, sem ninguém soletrar senha. A senha fica só no seu celular, e você ensina uma vez (digitando é melhor):
// "a senha do wifi é XXXX" (do Wi-Fi em que você está agora) ou "a senha do wifi Casa_5G é XXXX".
// "Esquece a senha do wifi" apaga.
public class WifiQr extends Activity {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern MOSTRAR = Pattern.compile(U + "(?:mostra|mostre|gera|gere|compartilha|compartilhe|passa|passe)"
      + "(?: o| a)? (?:wi-?fi|wifi|senha do wi-?fi|qr(?: code)? do wi-?fi)(?: (?:pra|para) (?:a |o )?(?:visita|visitas|ele|ela|eles|alguem))?[.!]*$|"
      + U + "(?:qr(?: code)? do wi-?fi|wi-?fi (?:pra|para) (?:a )?visita)[.!]*$");
  // a senha vem do texto ORIGINAL (maiúsculas e símbolos importam)
  private static final Pattern SALVAR = Pattern.compile("(?i)^(?:(?:ultron|jarvis)[,\\s]+)?(?:salva |guarda |anota )?(?:a )?senha do wi-?fi"
      + "(?: (?:da |do )?(?!e\\b|é\\b)(\\S+?))?\\s*(?:é|e|:|=)\\s*(\\S.*?)\\s*$");
  private static final Pattern ESQUECER = Pattern.compile(U + "(?:esquece|apaga) (?:a )?senha do wi-?fi[.!]*$");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    Matcher m = SALVAR.matcher(fala.trim());
    if (m.find() && !t.matches(".*\\b(qual|mostra)\\b.*")) {
      String rede = m.group(1) != null ? m.group(1) : redeAtual(c);
      if (rede == null) return "Não consegui ver em qual Wi-Fi você está. Diga assim: a senha do wifi NomeDaRede é SuaSenha.";
      String senha = m.group(2).replaceAll("[.!]+$", "");
      prefs(c).edit().putString("wifi_rede", rede).putString("wifi_senha", senha).apply();
      return "Guardei a senha do Wi-Fi " + rede + ". Quando chegar visita, diga: mostra o Wi-Fi para a visita.";
    }
    if (ESQUECER.matcher(t).find()) {
      prefs(c).edit().remove("wifi_rede").remove("wifi_senha").apply();
      return "Esqueci a senha do Wi-Fi.";
    }
    if (!MOSTRAR.matcher(t).find()) return null;
    if (prefs(c).getString("wifi_senha", "").isEmpty()) {
      return "Ainda não sei a senha do seu Wi-Fi. Conectado nele, digite: a senha do wifi é SuaSenha. Eu guardo só aqui no celular.";
    }
    c.startActivity(new Intent(c, WifiQr.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    return "Aqui está o Wi-Fi " + prefs(c).getString("wifi_rede", "") + ". É só a visita apontar a câmera para o código.";
  }

  @SuppressWarnings("deprecation")
  static String redeAtual(Context c) {
    try {
      WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
      WifiInfo wi = wm == null ? null : wm.getConnectionInfo();
      String s = wi == null ? null : wi.getSSID();
      if (s == null || s.contains("unknown ssid") || s.replace("\"", "").isEmpty()) return null;
      return s.replace("\"", "");
    } catch (Exception e) {
      return null;
    }
  }

  /** Texto do QR no padrão que as câmeras de Android e iPhone entendem. */
  static String conteudo(String rede, String senha) {
    return "WIFI:T:WPA;S:" + escapar(rede) + ";P:" + escapar(senha) + ";;";
  }

  private static String escapar(String s) {
    return s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"");
  }

  @Override
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    WindowManager.LayoutParams lp = getWindow().getAttributes();
    lp.screenBrightness = 1f; // brilho no máximo: a câmera da visita lê mais rápido
    getWindow().setAttributes(lp);
    String rede = prefs(this).getString("wifi_rede", "");
    String senha = prefs(this).getString("wifi_senha", "");
    float den = getResources().getDisplayMetrics().density;
    int lado = Math.round(Math.min(getResources().getDisplayMetrics().widthPixels * 0.82f, 340 * den));
    LinearLayout raiz = new LinearLayout(this);
    raiz.setOrientation(LinearLayout.VERTICAL);
    raiz.setGravity(Gravity.CENTER);
    raiz.setBackgroundColor(Tela.FUNDO);
    TextView titulo = new TextView(this);
    titulo.setText("WI-FI PARA VISITA");
    titulo.setTextColor(Tela.R_VIVO);
    titulo.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
    titulo.setTextSize(16);
    titulo.setLetterSpacing(0.2f);
    titulo.setGravity(Gravity.CENTER);
    raiz.addView(titulo);
    ImageView qr = new ImageView(this);
    qr.setBackgroundColor(Color.WHITE);
    int p = Math.round(14 * den);
    qr.setPadding(p, p, p, p);
    try {
      qr.setImageBitmap(gerar(conteudo(rede, senha), 600));
    } catch (Exception e) {
      titulo.setText("NÃO CONSEGUI GERAR O CÓDIGO");
    }
    LinearLayout.LayoutParams lq = new LinearLayout.LayoutParams(lado, lado);
    lq.setMargins(0, Math.round(22 * den), 0, Math.round(22 * den));
    raiz.addView(qr, lq);
    TextView info = new TextView(this);
    info.setText("Rede: " + rede + "\nSenha: " + senha + "\n\nAponte a câmera do celular para o código.\nToque para fechar.");
    info.setTextColor(Tela.R_CLARO);
    info.setTextSize(15);
    info.setGravity(Gravity.CENTER);
    raiz.addView(info);
    raiz.setOnClickListener(v -> finish());
    setContentView(raiz);
  }

  static Bitmap gerar(String texto, int tamanho) throws Exception {
    Map<EncodeHintType, Object> dicas = new HashMap<>();
    dicas.put(EncodeHintType.CHARACTER_SET, "UTF-8");
    dicas.put(EncodeHintType.MARGIN, 1);
    BitMatrix m = new QRCodeWriter().encode(texto, BarcodeFormat.QR_CODE, tamanho, tamanho, dicas);
    int w = m.getWidth(), h = m.getHeight();
    int[] px = new int[w * h];
    for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) px[y * w + x] = m.get(x, y) ? Color.BLACK : Color.WHITE;
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
  }
}
