package com.ultron.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// TRADUTOR AO VIVO: "modo tradutor inglês", "traduz para espanhol".
// Você fala em português → ele repete no outro idioma, em voz alta. Aí ele ouve a outra pessoa no idioma dela →
// repete em português. E assim vai, um de cada vez, até você dizer "sai do tradutor".
public class Tradutor {
  static volatile boolean ativo = false;
  static volatile boolean vezPortugues = true;
  static String nome = "inglês", codigo = "en-US";
  static Locale local = Locale.US;

  private static final String[] MODELOS = {"gemini-3.1-flash-lite", "gemini-2.5-flash"};
  private static final Map<String, String[]> IDIOMAS = new LinkedHashMap<>();
  static {
    IDIOMAS.put("ingles", new String[]{"inglês", "en-US"});
    IDIOMAS.put("espanhol", new String[]{"espanhol", "es-ES"});
    IDIOMAS.put("frances", new String[]{"francês", "fr-FR"});
    IDIOMAS.put("italiano", new String[]{"italiano", "it-IT"});
    IDIOMAS.put("alemao", new String[]{"alemão", "de-DE"});
    IDIOMAS.put("japones", new String[]{"japonês", "ja-JP"});
    IDIOMAS.put("chines", new String[]{"chinês", "zh-CN"});
    IDIOMAS.put("coreano", new String[]{"coreano", "ko-KR"});
    IDIOMAS.put("russo", new String[]{"russo", "ru-RU"});
    IDIOMAS.put("arabe", new String[]{"árabe", "ar-SA"});
    IDIOMAS.put("hindi", new String[]{"hindi", "hi-IN"});
    IDIOMAS.put("turco", new String[]{"turco", "tr-TR"});
    IDIOMAS.put("holandes", new String[]{"holandês", "nl-NL"});
    IDIOMAS.put("polones", new String[]{"polonês", "pl-PL"});
    IDIOMAS.put("ucraniano", new String[]{"ucraniano", "uk-UA"});
    IDIOMAS.put("grego", new String[]{"grego", "el-GR"});
    IDIOMAS.put("hebraico", new String[]{"hebraico", "he-IL"});
    IDIOMAS.put("guarani", new String[]{"guarani", "gn-PY"});
  }
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LIGAR = Pattern.compile(U + "(?:(?:liga|ativa|abre|entra no|inicia) )?(?:o )?(?:modo )?"
      + "(?:tradutor|traducao|interprete)(?: ao vivo)?(?: (?:para|pra|pro|em|de))?(?: o)? (\\w+)[.!]*$"
      + "|" + U + "(?:traduz|traduza|traduzir) (?:a conversa |tudo |o que eu falar )?(?:para|pra|pro|em) (?:o )?(\\w+)[.!]*$");
  private static final Pattern SAIR = Pattern.compile(U + "(sai|saia|sair|desliga|desligue|para|pare|fecha|encerra|termina|fim)"
      + "( do| o| de| da)?( modo)? ?(tradutor|traduzir|traducao|interprete)[.!]*$|^(chega de traduzir|fim da traducao)[.!]*$");

  static String idiomaDaVez() {
    return vezPortugues ? "pt-BR" : codigo;
  }

  /** Sair ou trocar de idioma: comandos que passam mesmo no meio da tradução. */
  static boolean ehComando(String fala) {
    String t = Abridor.normalizar(fala.trim());
    return SAIR.matcher(t).find() || LIGAR.matcher(t).find();
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (SAIR.matcher(t).find()) {
      if (!ativo) return null;
      ativo = false;
      vezPortugues = true;
      return "Tradutor desligado. Voltamos ao português, chefe.";
    }
    Matcher m = LIGAR.matcher(t);
    if (!m.find()) return null;
    String pedido = m.group(1) != null ? m.group(1) : m.group(2);
    String[] id = IDIOMAS.get(pedido);
    if (id == null) {
      for (Map.Entry<String, String[]> e : IDIOMAS.entrySet()) if (pedido.startsWith(e.getKey().substring(0, 4))) id = e.getValue();
    }
    if (id == null && pedido.matches("mim|ele|ela|voce|nos|eles|elas|isso|isto|tudo")) return null;
    if (id == null) return "Ainda não sei traduzir " + pedido + ", chefe. Tente inglês, espanhol, francês, italiano, alemão, "
        + "japonês, chinês ou coreano.";
    nome = id[0];
    codigo = id[1];
    local = Locale.forLanguageTag(codigo);
    ativo = true;
    vezPortugues = true;
    return "Modo tradutor em " + nome + ". Fale em português que eu repito em " + nome
        + "; depois eu ouço a outra pessoa e traduzo para você. Para parar, diga: sai do tradutor.";
  }

  /** Traduz a fala da vez. Rode fora da tela. */
  static String traduzir(String chave, String texto, boolean doPortugues) throws Exception {
    String de = doPortugues ? "português do Brasil" : nome, para = doPortugues ? nome : "português do Brasil";
    String sistema = "Você é um intérprete simultâneo. Traduza a fala de " + de + " para " + para + ", do jeito que "
        + "uma pessoa nativa falaria em voz alta: natural, mesmo tom (educado, informal, gíria), sem explicar nada. "
        + "Responda SÓ com a tradução. Se a fala já estiver em " + para + ", repita ela igual.";
    JSONObject corpo = new JSONObject()
        .put("system_instruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", sistema))))
        .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
            .put("parts", new JSONArray().put(new JSONObject().put("text", texto)))))
        .put("generationConfig", new JSONObject().put("maxOutputTokens", 600));
    Exception ultimo = null;
    for (String modelo : MODELOS) {
      try {
        String r = enviar(modelo, chave, corpo);
        if (!r.isEmpty()) return r;
      } catch (Exception e) {
        ultimo = e;
      }
    }
    throw ultimo != null ? ultimo : new Exception("tradução vazia");
  }

  private static String enviar(String modelo, String chave, JSONObject corpo) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(
        "https://generativelanguage.googleapis.com/v1beta/models/" + modelo + ":generateContent").openConnection();
    h.setRequestMethod("POST");
    h.setDoOutput(true);
    h.setConnectTimeout(10000);
    h.setReadTimeout(30000);
    h.setRequestProperty("x-goog-api-key", chave);
    h.setRequestProperty("content-type", "application/json");
    try (OutputStream os = h.getOutputStream()) {
      os.write(corpo.toString().getBytes(StandardCharsets.UTF_8));
    }
    int cod = h.getResponseCode();
    InputStream is = cod < 300 ? h.getInputStream() : h.getErrorStream();
    StringBuilder sb = new StringBuilder();
    if (is != null) {
      try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
        String l;
        while ((l = br.readLine()) != null) sb.append(l);
      }
    }
    h.disconnect();
    if (cod >= 300) throw new Exception(cod == 429 ? "limite grátis do Gemini atingido" : "erro " + cod + " na tradução");
    JSONArray cands = new JSONObject(sb.toString()).optJSONArray("candidates");
    if (cands == null || cands.length() == 0) return "";
    JSONObject cont = cands.getJSONObject(0).optJSONObject("content");
    JSONArray partes = cont == null ? null : cont.optJSONArray("parts");
    StringBuilder r = new StringBuilder();
    for (int i = 0; partes != null && i < partes.length(); i++) {
      JSONObject p = partes.getJSONObject(i);
      if (!p.optBoolean("thought")) r.append(p.optString("text"));
    }
    return r.toString().trim();
  }
}
