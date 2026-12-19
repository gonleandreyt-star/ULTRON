package com.ultron.app;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

// OLHOS DO ULTRON: "Ultron, o que é isso?", "lê isso pra mim", "traduz isso", "quanto custa isso",
// "que planta é essa", "olha isso". Ele abre a câmera, você tira a foto e o Gemini diz o que vê.
// A foto é apagada logo depois de analisada.
public class Visao {
  private static final String[] MODELOS = {"gemini-3.1-flash-lite", "gemini-2.5-flash"};
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final String COISA = "(isso|isto|aqui|essa|esse|esta|este|essa coisa|esse negocio)";
  private static final Pattern PEDIDO = Pattern.compile(
      U + "(?:o )?que (?:e|eh|foi) " + COISA + "(?: aqui)?[?!.]*$"                                  // o que é isso?
      + "|" + U + "(?:olha|olhe|ve|veja|enxerga|analisa|analise|identifica|identifique|escaneia|escaneie|examina|descreve|descreva|"
      + "le|leia|ler|traduz|traduza|traduzir)(?: pra mim| para mim)? "
      + COISA + "\\b.*$"                                                                            // lê isso pra mim
      + "|" + U + "(?:que|qual|quem) (?:\\w+ ){0,2}(?:e|eh) " + COISA + "[?!.]*$"                    // que planta é essa?
      + "|" + U + "quanto (?:custa|vale|deve custar) " + COISA + "\\b.*$"                           // quanto custa isso?
      + "|\\b(?:usa|use|com|pela|na) (?:a )?camera\\b.*\\b(?:olha|ve|veja|le|leia|me diz|identifica|analisa|o que)\\b.*"
      + "|\\b(?:o que voce (?:esta )?(?:ve|vendo|enxerga)|modo visao|abre (?:os )?(?:seus )?olhos)\\b.*");
  // perguntas parecidas que já têm comando próprio (não precisam de câmera)
  private static final Pattern NAO = Pattern.compile(
      "\\b(musica|cancao|som|barulho|toque|horas?|dia|data|semana|mes|ano|tempo|clima|bateria|lugar|endereco|app|aplicativo|"
      + "notificac\\w*|mensage\\w*|audio|tela|site|planilha|protocolo)\\b");

  /** Diz se a frase pede para o ULTRON olhar pela câmera. */
  static boolean pedido(String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (!PEDIDO.matcher(t).find()) return false;
    // "lê isso" logo depois de uma notificação ou "que dia é esse" não é câmera
    return !NAO.matcher(t).find() || t.contains("camera");
  }

  // ---------- a foto ----------
  /** Cria um lugar para a câmera salvar a foto (em Imagens/ULTRON). Devolve null se não der. */
  static Uri criarFoto(Context c) {
    try {
      ContentValues v = new ContentValues();
      v.put(MediaStore.MediaColumns.DISPLAY_NAME, "ultron_visao_" + System.currentTimeMillis() + ".jpg");
      v.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
      if (Build.VERSION.SDK_INT >= 29) v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ULTRON");
      return c.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
    } catch (Exception e) {
      return null;
    }
  }

  static void apagar(Context c, Uri u) {
    if (u == null) return;
    try {
      c.getContentResolver().delete(u, null, null);
    } catch (Exception ignorado) {
      // fica na galeria
    }
  }

  /** Lê a foto, deixa em pé, reduz para no máximo 1600 px e devolve em base64 (JPEG). Null se não houver foto. */
  static String preparar(Context c, Uri u) {
    try {
      BitmapFactory.Options tam = new BitmapFactory.Options();
      tam.inJustDecodeBounds = true;
      try (InputStream is = c.getContentResolver().openInputStream(u)) {
        BitmapFactory.decodeStream(is, null, tam);
      }
      if (tam.outWidth <= 0 || tam.outHeight <= 0) return null; // a câmera foi cancelada
      int escala = 1;
      while (Math.max(tam.outWidth, tam.outHeight) / (escala * 2) >= 1600) escala *= 2;
      BitmapFactory.Options o = new BitmapFactory.Options();
      o.inSampleSize = escala;
      Bitmap b;
      try (InputStream is = c.getContentResolver().openInputStream(u)) {
        b = BitmapFactory.decodeStream(is, null, o);
      }
      if (b == null) return null;
      int giro = 0;
      try (InputStream is = c.getContentResolver().openInputStream(u)) {
        int or = new ExifInterface(is).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        giro = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180
            : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
      } catch (Exception ignorado) {
        // sem informação de rotação
      }
      int maior = Math.max(b.getWidth(), b.getHeight());
      float f = maior > 1600 ? 1600f / maior : 1f;
      if (giro != 0 || f < 1f) {
        Matrix m = new Matrix();
        m.postScale(f, f);
        m.postRotate(giro);
        Bitmap nova = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (nova != b) b.recycle();
        b = nova;
      }
      ByteArrayOutputStream bo = new ByteArrayOutputStream();
      b.compress(Bitmap.CompressFormat.JPEG, 85, bo);
      b.recycle();
      return Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
    } catch (Exception e) {
      return null;
    }
  }

  // ---------- o Gemini olha ----------
  /** Manda a foto e a pergunta ao Gemini e devolve a resposta falada. Rode fora da tela (em outra thread). */
  static String analisar(Context c, String chave, String jpeg, String pergunta) throws Exception {
    String sistema = Cerebro.sistema(c, false)
        + "\n\nO chefe acabou de te mostrar uma foto tirada agora pela câmera do celular e perguntou: \"" + pergunta + "\". "
        + "Responda sobre o que aparece na foto. Se ele pediu para ler, leia o texto (resuma se for longo). Se pediu para "
        + "traduzir, traduza para o português. Se perguntou preço, dê uma faixa aproximada no Brasil e diga que é estimativa. "
        + "Se for uma conta ou exercício, resolva. Se ele só disse 'olha isso' ou 'o que é isso', diga o que é e o detalhe "
        + "mais útil. Não identifique pessoas pelo rosto. Se a foto estiver escura, borrada ou cortada, diga e peça outra. "
        + "Fale no máximo 3 frases, com a sua personalidade.";
    JSONObject corpo = new JSONObject()
        .put("system_instruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", sistema))))
        .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
            .put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", "image/jpeg").put("data", jpeg)))
            .put(new JSONObject().put("text", pergunta)))))
        .put("generationConfig", new JSONObject().put("maxOutputTokens", 2048));
    Exception ultimo = null;
    for (String modelo : MODELOS) {
      try {
        String r = enviar(modelo, chave, corpo);
        if (!r.isEmpty()) return r;
      } catch (Agente.Falha f) {
        if (f.codigo == 401 || f.codigo == 403) throw new Exception(f.getMessage());
        ultimo = f;
      }
    }
    throw ultimo != null ? new Exception(ultimo.getMessage()) : new Exception("Olhei, mas fiquei sem palavras, chefe. Tente outra foto.");
  }

  private static String enviar(String modelo, String chave, JSONObject corpo) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(
        "https://generativelanguage.googleapis.com/v1beta/models/" + modelo + ":generateContent").openConnection();
    h.setRequestMethod("POST");
    h.setDoOutput(true);
    h.setConnectTimeout(15000);
    h.setReadTimeout(90000);
    h.setRequestProperty("x-goog-api-key", chave);
    h.setRequestProperty("content-type", "application/json");
    try (OutputStream os = h.getOutputStream()) {
      os.write(corpo.toString().getBytes(StandardCharsets.UTF_8));
    }
    int codigo = h.getResponseCode();
    String txt = ler(codigo < 300 ? h.getInputStream() : h.getErrorStream());
    h.disconnect();
    if (codigo >= 300) {
      String msg = codigo == 429 ? "Limite grátis do Gemini atingido por agora. Até meus olhos precisam de descanso, chefe."
          : codigo == 401 || codigo == 403 ? "A chave do Gemini não aceitou a foto. Confira a chave no ⚙, chefe."
          : "Não consegui analisar a foto agora (erro " + codigo + "), chefe.";
      throw new Agente.Falha(codigo, msg);
    }
    JSONArray cands = new JSONObject(txt).optJSONArray("candidates");
    if (cands == null || cands.length() == 0) return "";
    JSONObject cont = cands.getJSONObject(0).optJSONObject("content");
    JSONArray partes = cont == null ? null : cont.optJSONArray("parts");
    StringBuilder sb = new StringBuilder();
    for (int i = 0; partes != null && i < partes.length(); i++) {
      JSONObject p = partes.getJSONObject(i);
      if (!p.optBoolean("thought")) sb.append(p.optString("text"));
    }
    return sb.toString().trim();
  }

  private static String ler(InputStream is) throws Exception {
    if (is == null) return "";
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
      String linha;
      while ((linha = br.readLine()) != null) sb.append(linha).append('\n');
    }
    return sb.toString();
  }
}
