package com.ultron.app;

import android.app.Notification;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// RESPOSTAS AUTOMÁTICAS NO SEU JEITO: chegou mensagem (WhatsApp, Telegram, SMS, Instagram, Messenger), o ULTRON lê a
// conversa, escreve como o chefe escreveria (gírias, abreviações, palavrão se ele fala assim) e responde sozinho.
// O jeito do chefe ele aprende lendo as mensagens que o chefe manda no WhatsApp (quando a conversa está aberta na tela).
// Travas: não responde grupos (a não ser que mandem), golpe, quem o chefe excluiu, nem enquanto o chefe está no app
// conversando; espera uns segundos (dá tempo do chefe responder antes); não promete nada nem fala de dinheiro, senha ou
// código; não ameaça, não ofende por ódio, não humilha; se alguém perguntar se é robô ou pedir uma decisão, não
// responde e avisa o chefe. Comandos: "liga/desliga as respostas automáticas", "não responde a Maria sozinho",
// "pode responder a Maria de novo", "responde os grupos também", "o que você respondeu sozinho?".
public class RespostaAuto {
  private static final long ESPERA = 20000;             // parece gente: responde ~20 s depois que a mensagem chegou
  private static final long JUNTAR = 4000;              // espera 4 s por mais mensagens seguidas antes de pensar
  private static final long INTERVALO_PESSOA = 90000;   // no máximo uma resposta a cada 1,5 min por pessoa
  private static final int MAX_HORA_PESSOA = 6, MAX_DIA = 80;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ligue|ativa|ative|desliga|desligue|desativa|desative|para|pare)"
      + "(?: de)? (as |a )?(respostas? automaticas?|resposta sozinho|responder sozinho|auto ?resposta)[.!]*$"
      + "|" + U + "(responde|responda) (as mensagens )?(sozinho|por mim)[.!]*$");
  // "não responde a Maria", "não responde mais o João sozinho", "para de responder a minha mãe"
  private static final Pattern EXCLUIR = Pattern.compile(U + "(nao|para de|pare de|nunca) (?:mais )?(responde|responda|responder|responda mais)"
      + " (?:mais )?(a |o |pra |pro |para |as mensagens d[aoe] )?(.+?)(?: (sozinho|automaticamente|por mim|mais|nunca))?[.!]*$");
  private static final Pattern QUEM_FORA = Pattern.compile("\\b(?:quem|quais contatos) (?:voce )?(?:nao responde|nao esta respondendo|esta fora das respostas)\\b");
  private static final Pattern INCLUIR = Pattern.compile(U + "(pode|volta a) responder (a |o |pra |pro |para )?(.+?)"
      + " (de novo|sozinho|automaticamente|outra vez)[.!]*$");
  private static final Pattern GRUPOS = Pattern.compile(U + "(responde|responda|inclui|incluir|nao responde|nao responda|tira|exclui)"
      + " (os |nos )?grupos( tambem)?[.!]*$");
  private static final Pattern LOG = Pattern.compile("\\bo que (voce )?(respondeu|mandou) (sozinho|por mim|hoje|automaticamente)\\b"
      + "|\\brespostas automaticas (de hoje|enviadas)\\b");
  private static final Pattern MIDIA = Pattern.compile("^(?:📷|🎤|🎥|📄|📎|🎵|📍|👤|🖼|▶|GIF|Figurinha|Sticker|Foto|Áudio|Vídeo|"
      + "Mensagem de voz|Documento|Localização|Contato|Esta mensagem foi apagada|Mensagem apagada)", Pattern.CASE_INSENSITIVE);

  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static final Map<String, Runnable> pendentes = new HashMap<>();
  private static final Map<String, Long> chegada = new HashMap<>(); // quando chegou a 1ª mensagem ainda sem resposta
  private static final Pattern DIAGNOSTICO = Pattern.compile("\\bpor que (?:voce )?(?:nao|não) respondeu\\b|"
      + "\\bdiagnostico das respostas(?: automaticas)?\\b|\\b(?:as )?respostas automaticas (?:nao|não) (?:estao|tao|esta|ta) funcionando\\b");
  private static long ultimaLeitura = 0;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligada(Context c) {
    return prefs(c).getBoolean("auto_resp", false);
  }

  // =====================================================================
  // Chegou mensagem (chamado pelo AvisoService)
  // =====================================================================
  static void chegou(Context contexto, StatusBarNotification sbn, String pacote, String quem, String texto,
                     Notification.Action acao) {
    try {
      final Context c = contexto.getApplicationContext();
      anotar(c, pacote, quem, "Ela/Ele: " + texto); // a conversa fica guardada mesmo com as respostas desligadas
      if (excluido(c, quem)) { // contato que o chefe tirou: nem resposta automática, nem modo fantasma
        if (ligada(c) || Fantasma.ativo(c)) motivo(c, quem, "você pediu para não responder essa pessoa");
        return;
      }
      if (Fantasma.ativo(c)) { // modo fantasma: uma resposta curta por pessoa e anota quem procurou
        Fantasma.chegou(c, sbn, quem, acao);
        return;
      }
      if (!ligada(c)) return;
      if (acao == null) {
        motivo(c, quem, "o app não deixa responder pela notificação");
        return;
      }
      if (MIDIA.matcher(texto.trim()).find()) {
        motivo(c, quem, "era foto, áudio ou figurinha");
        return;
      }
      Bundle ex = sbn.getNotification().extras;
      // grupo: o próprio app avisa, ou o título vem como "Grupo: Fulano"
      boolean grupo = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false) || quem.matches(".+?: .+");
      if (grupo && !prefs(c).getBoolean("auto_grupos", false)) {
        motivo(c, quem, "é grupo (diga: responde os grupos também)");
        return;
      }
      if (Sentinela.pontuar(Abridor.normalizar(quem + " " + texto), new ArrayList<>()) >= 4) {
        motivo(c, quem, "a mensagem tem cara de golpe");
        return;
      }
      String historico = historicoDaNotificacao(ex);
      // junta mensagens seguidas da mesma pessoa; o relógio dos 20 s conta desde a primeira
      String chave = pacote + "|" + quem;
      Runnable antes = pendentes.remove(chave);
      if (antes != null) UI.removeCallbacks(antes);
      if (!chegada.containsKey(chave)) chegada.put(chave, SystemClock.uptimeMillis());
      final long primeira = chegada.get(chave);
      Runnable r = () -> {
        pendentes.remove(chave);
        new Thread(() -> responder(c, pacote, quem, historico, acao, primeira, chave)).start();
      };
      pendentes.put(chave, r);
      UI.postDelayed(r, JUNTAR);
    } catch (Exception ignorado) {
      // nunca derruba as notificações
    }
  }

  private static void responder(Context c, String pacote, String quem, String historicoNotif, Notification.Action acao,
                                long primeira, String chaveConv) {
    try {
      SharedPreferences p = prefs(c);
      if (!ligada(c)) return;
      if (pacote.equals(Controle.appNaFrente())) {
        chegada.remove(chaveConv);
        motivo(c, quem, "você estava com o app aberto, conversando");
        return;
      }
      long agora = System.currentTimeMillis();
      String kq = "auto_ult_" + Integer.toHexString((pacote + quem).hashCode());
      if (agora - p.getLong(kq, 0) < INTERVALO_PESSOA) {
        chegada.remove(chaveConv);
        motivo(c, quem, "já tinha respondido essa pessoa há menos de 1 min e meio");
        return;
      }
      String hoje = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date());
      int dia = hoje.equals(p.getString("auto_dia", "")) ? p.getInt("auto_dia_n", 0) : 0;
      if (dia >= MAX_DIA) {
        motivo(c, quem, "chegou no limite de " + MAX_DIA + " respostas no dia");
        return;
      }
      String kh = "auto_hora_" + Integer.toHexString((pacote + quem).hashCode());
      String horaAtual = new SimpleDateFormat("yyyyMMddHH", Locale.ROOT).format(new Date());
      String[] hr = p.getString(kh, "").split("\\|");
      int naHora = hr.length == 2 && hr[0].equals(horaAtual) ? Integer.parseInt(hr[1]) : 0;
      if (naHora >= MAX_HORA_PESSOA) {
        motivo(c, quem, "já respondeu essa pessoa " + MAX_HORA_PESSOA + " vezes nesta hora");
        return;
      }
      String chave = p.getString("chave", "");
      if (chave.isEmpty()) {
        motivo(c, quem, "falta a chave do Gemini");
        return;
      }

      String conversa = historicoNotif.isEmpty() ? conversaGuardada(c, pacote, quem) : historicoNotif;
      String sistema = "Você vai escrever UMA resposta de mensagem COMO SE FOSSE O PRÓPRIO DONO DO CELULAR (o chefe), não "
          + "como assistente. Imite o jeito dele: tamanho, gírias, abreviações, emojis, pontuação, maiúsculas e palavrões "
          + "exatamente como ele usa (se ele xinga de brincadeira com essa pessoa, pode; se ele é educado com ela, seja). "
          + "Responda dentro do assunto da conversa, curto e natural, como gente no celular. "
          + "NUNCA: ameaças, ódio contra grupos, humilhar ou assediar a pessoa, mentir sobre fatos graves, prometer ou "
          + "marcar compromisso, aceitar convite, falar de dinheiro, Pix, senhas, códigos ou dados pessoais. "
          + "Se a mensagem pedir uma decisão do chefe, uma informação que você não tem, algo sério (doença, morte, briga "
          + "feia, trabalho importante), ou perguntar se é robô ou resposta automática: NÃO responda. "
          + "Saída: só um JSON {\"responder\": true/false, \"texto\": \"a mensagem\", \"motivo\": \"por que não respondeu\"}.";
      String pedido = "App: " + pacote + "\nPessoa: " + quem + "\n\nJeito do chefe escrever (mensagens que ELE mandou):\n"
          + exemplos(c, quem) + "\n\nConversa (mais antiga primeiro, a última é a que chegou):\n" + conversa;
      JSONObject r;
      try {
        String bruto = Agente.gerar(chave, sistema, pedido, true, 500).trim();
        if (bruto.startsWith("```")) bruto = bruto.replaceAll("^```(?:json)?|```$", "").trim();
        r = new JSONObject(bruto);
      } catch (Exception e) {
        chegada.remove(chaveConv);
        motivo(c, quem, "o cérebro (Gemini) falhou: " + e.getMessage());
        return;
      }
      if (!r.optBoolean("responder") || r.optString("texto").trim().isEmpty()) {
        chegada.remove(chaveConv);
        String motivo = r.optString("motivo", "precisa de você");
        motivo(c, quem, "decidi não responder: " + motivo);
        Proativo.notificar(c, 7100 + Math.abs(quem.hashCode() % 50), "ULTRON não respondeu " + quem,
            motivo + ". Responda você.", new Intent(c, MainActivity.class));
        return;
      }
      String texto = r.optString("texto").trim();
      // a resposta já está pronta: espera completar os 20 s desde que a mensagem chegou (parece gente)
      long falta = primeira + ESPERA - SystemClock.uptimeMillis();
      if (falta > 0) SystemClock.sleep(falta);
      chegada.remove(chaveConv);
      if (pacote.equals(Controle.appNaFrente())) { // o chefe abriu a conversa enquanto eu escrevia
        motivo(c, quem, "você abriu a conversa antes de eu mandar");
        return;
      }
      if (!enviar(c, acao, texto)) {
        motivo(c, quem, "o app recusou o envio pela notificação (a notificação pode ter sumido)");
        return;
      }
      motivo(c, quem, "respondi em " + ((SystemClock.uptimeMillis() - primeira) / 1000) + " s");
      p.edit().putLong(kq, agora).putString("auto_dia", hoje).putInt("auto_dia_n", dia + 1)
          .putString(kh, horaAtual + "|" + (naHora + 1)).apply();
      anotar(c, pacote, quem, "Você (ULTRON): " + texto);
      registrar(c, quem, texto);
      Proativo.notificar(c, 7000 + Math.abs(quem.hashCode() % 50), "ULTRON respondeu " + quem, texto,
          new Intent(c, MainActivity.class));
    } catch (Exception e) {
      chegada.remove(chaveConv);
      motivo(c, quem, "erro: " + e.getMessage());
    }
  }

  /** Guarda o que aconteceu com cada mensagem (as 6 últimas) para o chefe saber por que respondeu ou não. */
  private static synchronized void motivo(Context c, String quem, String porque) {
    try {
      JSONArray l = new JSONArray(prefs(c).getString("auto_motivos", "[]"));
      String hora = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date());
      l.put(hora + " " + quem + ": " + porque);
      while (l.length() > 6) l.remove(0);
      prefs(c).edit().putString("auto_motivos", l.toString()).apply();
    } catch (Exception ignorado) {
      // segue
    }
  }

  private static boolean enviar(Context c, Notification.Action a, String texto) {
    try {
      RemoteInput[] ri = a.getRemoteInputs();
      if (ri == null || ri.length == 0) return false;
      Bundle b = new Bundle();
      for (RemoteInput r : ri) b.putCharSequence(r.getResultKey(), texto);
      Intent i = new Intent();
      RemoteInput.addResultsToIntent(ri, i, b);
      a.actionIntent.send(c, 0, i);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  /** As últimas mensagens que o próprio app põe na notificação (estilo conversa), quando tem. */
  private static String historicoDaNotificacao(Bundle ex) {
    try {
      Parcelable[] ms = ex.getParcelableArray(Notification.EXTRA_MESSAGES);
      if (ms == null || ms.length == 0) return "";
      StringBuilder sb = new StringBuilder();
      for (int i = Math.max(0, ms.length - 12); i < ms.length; i++) {
        if (!(ms[i] instanceof Bundle)) continue;
        Bundle m = (Bundle) ms[i];
        CharSequence t = m.getCharSequence("text");
        CharSequence de = m.getCharSequence("sender");
        if (t == null) continue;
        sb.append(de == null ? "Você" : de).append(": ").append(t).append('\n');
      }
      return sb.toString().trim();
    } catch (Exception e) {
      return "";
    }
  }

  // =====================================================================
  // Conversas e o jeito do chefe (guardados no celular)
  // =====================================================================
  private static String chaveConversa(String pacote, String quem) {
    return "conv_" + Integer.toHexString((pacote + "|" + Abridor.normalizar(quem)).hashCode());
  }

  private static synchronized void anotar(Context c, String pacote, String quem, String linha) {
    String k = chaveConversa(pacote, quem);
    List<String> ls = new ArrayList<>();
    String antes = prefs(c).getString(k, "");
    if (!antes.isEmpty()) ls.addAll(Arrays.asList(antes.split("\n")));
    ls.add(linha.replace('\n', ' '));
    while (ls.size() > 14) ls.remove(0);
    prefs(c).edit().putString(k, String.join("\n", ls)).apply();
  }

  private static String conversaGuardada(Context c, String pacote, String quem) {
    return prefs(c).getString(chaveConversa(pacote, quem), "");
  }

  /** Exemplos do jeito do chefe: primeiro com essa pessoa, depois em geral. */
  private static String exemplos(Context c, String quem) {
    String pessoa = prefs(c).getString("estilo_" + Integer.toHexString(Abridor.normalizar(quem).hashCode()), "");
    String geral = prefs(c).getString("estilo_geral", "");
    if (pessoa.isEmpty() && geral.isEmpty()) return "(ainda não vi nenhuma: escreva curto, informal, jeito brasileiro de celular)";
    return (pessoa.isEmpty() ? "" : "Com " + quem + ":\n" + pessoa + "\n") + (geral.isEmpty() ? "" : "Em geral:\n" + geral);
  }

  private static synchronized void aprender(Context c, String quem, String msg) {
    String m = msg.replace('\n', ' ').trim();
    if (m.isEmpty() || m.length() > 300) return;
    for (String k : new String[]{"estilo_geral", quem == null ? null : "estilo_" + Integer.toHexString(Abridor.normalizar(quem).hashCode())}) {
      if (k == null) continue;
      int max = k.equals("estilo_geral") ? 40 : 15;
      List<String> ls = new ArrayList<>();
      String antes = prefs(c).getString(k, "");
      if (!antes.isEmpty()) ls.addAll(Arrays.asList(antes.split("\n")));
      if (ls.contains(m)) continue;
      ls.add(m);
      while (ls.size() > max) ls.remove(0);
      prefs(c).edit().putString(k, String.join("\n", ls)).apply();
    }
  }

  /**
   * Chamado pelo Controle quando o WhatsApp muda na tela: lê as bolhas da direita (o que o chefe mandou) para aprender
   * o jeito dele. No máximo a cada 4 segundos.
   */
  static void observar(Controle s, AccessibilityEvent e) {
    try {
      CharSequence pc = e.getPackageName();
      if (pc == null) return;
      String pacote = pc.toString();
      if (!pacote.equals("com.whatsapp") && !pacote.equals("com.whatsapp.w4b")) return;
      long agora = SystemClock.uptimeMillis();
      if (agora - ultimaLeitura < 4000) return;
      ultimaLeitura = agora;
      AccessibilityNodeInfo raiz = s.getRootInActiveWindow();
      if (raiz == null) return;
      String quem = null;
      List<AccessibilityNodeInfo> nomes = raiz.findAccessibilityNodeInfosByViewId(pacote + ":id/conversation_contact_name");
      if (nomes != null && !nomes.isEmpty() && nomes.get(0).getText() != null) quem = nomes.get(0).getText().toString();
      if (quem == null) return; // não é uma conversa aberta
      List<AccessibilityNodeInfo> msgs = raiz.findAccessibilityNodeInfosByViewId(pacote + ":id/message_text");
      if (msgs == null) return;
      int largura = s.getResources().getDisplayMetrics().widthPixels;
      Rect r = new Rect();
      for (AccessibilityNodeInfo n : msgs) {
        if (n.getText() == null) continue;
        n.getBoundsInScreen(r);
        String t = n.getText().toString();
        if (r.right > largura * 0.8f && r.left > largura * 0.18f) {
          aprender(s, quem, t); // bolha da direita: o chefe que mandou
        }
      }
    } catch (Exception ignorado) {
      // tela estranha: tenta na próxima
    }
  }

  // =====================================================================
  // Exclusões, registro e comandos
  // =====================================================================
  static boolean excluido(Context c, String quem) {
    String q = " " + Abridor.normalizar(quem).replaceAll("[^a-z0-9]+", " ").trim() + " ";
    if (q.trim().isEmpty()) return false;
    for (String x : prefs(c).getString("auto_fora", "").split("\n")) {
      String n = Abridor.normalizar(x).replaceAll("[^a-z0-9]+", " ").trim();
      // palavra inteira: "ana" não pega "Mariana"; "mae" pega "Mãe ❤️"
      if (!n.isEmpty() && (q.contains(" " + n + " ") || (" " + n + " ").contains(q))) return true;
    }
    return false;
  }

  private static String diagnostico(Context c) {
    if (!ligada(c)) return "As respostas automáticas estão desligadas, chefe. Diga: liga as respostas automáticas.";
    StringBuilder r = new StringBuilder();
    if (AvisoService.ativo == null) {
      Notificacoes.religar(c);
      r.append("Meu acesso às notificações tinha caído; pedi para religar. Se continuar, desligue e ligue o ULTRON em Acesso às notificações. ");
    }
    if (!Controle.ligado()) r.append("O controle de apps está desligado, então não sei se você está no WhatsApp. ");
    try {
      JSONArray l = new JSONArray(prefs(c).getString("auto_motivos", "[]"));
      if (l.length() == 0) r.append("Nenhuma mensagem chegou até mim desde a atualização.");
      else {
        r.append("O que aconteceu com as últimas mensagens: ");
        for (int i = l.length() - 1; i >= 0; i--) r.append(l.getString(i)).append(i > 0 ? "; " : ".");
      }
    } catch (Exception e) {
      r.append("Não consegui ler o histórico.");
    }
    return r.toString();
  }

  private static void registrar(Context c, String quem, String texto) {
    String hora = new SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new Date());
    List<String> ls = new ArrayList<>();
    String antes = prefs(c).getString("auto_log", "");
    if (!antes.isEmpty()) ls.addAll(Arrays.asList(antes.split("\n")));
    ls.add(hora + " para " + quem + ": " + texto.replace('\n', ' '));
    while (ls.size() > 20) ls.remove(0);
    prefs(c).edit().putString("auto_log", String.join("\n", ls)).apply();
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (DIAGNOSTICO.matcher(t).find()) return diagnostico(c);
    Matcher m = LIGAR.matcher(t);
    if (m.find()) {
      boolean desligar = m.group(1) != null && (m.group(1).startsWith("des") || m.group(1).startsWith("par"));
      prefs(c).edit().putBoolean("auto_resp", !desligar).apply();
      if (desligar) return "Respostas automáticas desligadas. Agora você responde suas mensagens, chefe.";
      boolean controle = Controle.ligado();
      return "Respostas automáticas ligadas, chefe. Respondo todo mundo no seu jeito, uns 20 segundos depois de chegar. "
          + "Grupos ficam de fora. " + (controle ? "Abra suas conversas no WhatsApp de vez em quando: é lendo o que você "
          + "manda que eu aprendo a escrever igual." : "Ligue o controle de apps na Acessibilidade para eu aprender o seu "
          + "jeito de escrever.");
    }
    if (QUEM_FORA.matcher(t).find()) {
      String lista = prefs(c).getString("auto_fora", "").trim();
      return lista.isEmpty() ? "Respondo todo mundo, chefe. Ninguém está de fora."
          : "Não respondo sozinho: " + lista.replace("\n", ", ") + ". Nem no modo fantasma.";
    }
    if ((m = EXCLUIR.matcher(t)).find() && !m.group(4).trim().matches("(?:nada|ninguem|isso|agora|ele|ela|(?:os |nos )?grupos(?: tambem)?)")) {
      String q = m.group(4).trim().replaceAll("^(?:a |o |minha |meu )", "");
      String lista = prefs(c).getString("auto_fora", "");
      prefs(c).edit().putString("auto_fora", lista.isEmpty() ? q : lista + "\n" + q).apply();
      return "Certo, chefe: " + q + " eu não respondo sozinho, nem no modo fantasma. Para desfazer: pode responder " + q + " de novo.";
    }
    if ((m = INCLUIR.matcher(t)).find()) {
      String q = m.group(3).trim();
      List<String> fica = new ArrayList<>();
      for (String x : prefs(c).getString("auto_fora", "").split("\n")) if (!x.isEmpty() && !x.equals(q)) fica.add(x);
      prefs(c).edit().putString("auto_fora", String.join("\n", fica)).apply();
      return "Feito: volto a responder " + q + " sozinho, chefe.";
    }
    if ((m = GRUPOS.matcher(t)).find()) {
      boolean incluir = !(m.group(1).startsWith("nao") || m.group(1).startsWith("tira") || m.group(1).startsWith("exclui"));
      prefs(c).edit().putBoolean("auto_grupos", incluir).apply();
      return incluir ? "Agora respondo nos grupos também, chefe. Cuidado com o grupo da família."
          : "Grupos de fora: lá eu não respondo, chefe.";
    }
    if (LOG.matcher(t).find()) {
      String g = prefs(c).getString("auto_log", "");
      if (g.isEmpty()) return "Ainda não respondi ninguém sozinho, chefe.";
      String[] ls = g.split("\n");
      List<String> ult = new ArrayList<>();
      for (int i = Math.max(0, ls.length - 5); i < ls.length; i++) ult.add(ls[i].replaceFirst("^\\S+ (\\S+) ", "às $1, "));
      return "Respondi sozinho: " + String.join("; ", ult) + ".";
    }
    return null;
  }
}
