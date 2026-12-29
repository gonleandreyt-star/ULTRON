package com.ultron.app;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Procura versão nova do ULTRON no GitHub, baixa e abre o instalador do Android.
// Com a assinatura fixa, a versão nova entra por cima: memória e permissões continuam.
public class Atualizador {
  // O mesmo repositório publica o ULTRON (ultron-vNNN, ULTRON.apk) e o JARVIS (jarvis-vNNN, JARVIS.apk):
  // cada app procura só as versões com a sua etiqueta.
  private static final String ETIQUETA = "ultron-v";
  private static final String ARQUIVO = "ULTRON.apk";
  private static final String REPO = "gonleandreyt-star/Ultron";
  private static final String API = "https://api.github.com/repos/" + REPO + "/releases?per_page=40";
  private static final String TIPO_APK = "application/vnd.android.package-archive";
  private static final long INTERVALO = 6 * 3600_000L; // procura sozinho no máximo a cada 6 horas
  private static final Handler UI = new Handler(Looper.getMainLooper());

  private static final Pattern PROCURAR = Pattern.compile(
      "\\b(tem|ha|existe|procura|procure|verifica|verifique|busca|busque|checa|cheque)\\b.*\\b(atualizac\\w*|versao nova|nova versao)"
          + "|\\b(atualiza|atualize|atualizar)\\b.*\\b(voce|ultron|app|aplicativo|sistema|agora)\\b|^(se )?atualiz[ae][.!]*$");
  private static final Pattern VERSAO = Pattern.compile("\\b(qual|que)\\b.*\\b(sua|tua|a) versao\\b|\\bem que versao\\b");
  private static final Pattern INSTALAR = Pattern.compile(
      "^(sim|pode|bora|claro|quero|manda ver|vai)( (sim|pode|chefe))?[.!]*$|^(pode |sim,? )?(instala|instale|instalar|atualiza|atualize|atualizar)\\b");

  /** O que fazer com uma frase para mostrar/falar. */
  interface Resposta {
    void dizer(String texto);
  }

  private static String pendenteUrl;
  private static int pendenteVersao;
  private static long pendenteDesde; // o "sim" só vale por 5 minutos depois da pergunta

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  @SuppressWarnings("deprecation")
  static int versaoAtual(Context c) {
    try {
      return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
    } catch (Exception e) {
      return 0;
    }
  }

  /** Comandos de voz. Devolve a resposta imediata ou null. */
  static String comando(Activity a, String fala, Resposta r) {
    String t = Abridor.normalizar(fala);
    if (pendenteUrl != null && System.currentTimeMillis() - pendenteDesde < 5 * 60_000L && INSTALAR.matcher(t).find()) {
      baixar(a, pendenteUrl, pendenteVersao, r);
      return "Baixando a versão " + pendenteVersao + ", chefe. Quando terminar, é só confirmar a instalação.";
    }
    if (VERSAO.matcher(t).find()) {
      return "Estou na versão " + versaoAtual(a) + ", chefe. Diga \"procura atualização\" para eu conferir se tem nova.";
    }
    if (PROCURAR.matcher(t).find()) {
      verificar(a, true, r);
      return "Verificando o GitHub, chefe.";
    }
    return null;
  }

  /** Procura versão nova. "pedido" = o chefe pediu (responde mesmo se não houver nada). */
  static void verificar(Activity a, boolean pedido, Resposta r) {
    long agora = System.currentTimeMillis();
    if (!pedido && agora - prefs(a).getLong("atualiz_ultima", 0) < INTERVALO) return;
    prefs(a).edit().putLong("atualiz_ultima", agora).apply();
    final int atual = versaoAtual(a);
    new Thread(() -> {
      int nova = 0;
      String url = null;
      try {
        HttpURLConnection h = (HttpURLConnection) new URL(API).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(15000);
        h.setRequestProperty("Accept", "application/vnd.github+json");
        h.setRequestProperty("User-Agent", "ULTRON");
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
          String linha;
          while ((linha = br.readLine()) != null) sb.append(linha);
        }
        h.disconnect();
        JSONArray lista = new JSONArray(sb.toString());
        for (int k = 0; k < lista.length(); k++) {
          JSONObject rel = lista.getJSONObject(k);
          String tag = rel.optString("tag_name");
          if (!tag.startsWith(ETIQUETA) || rel.optBoolean("draft")) continue;
          int v;
          try {
            v = Integer.parseInt(tag.substring(ETIQUETA.length()));
          } catch (NumberFormatException e) {
            continue;
          }
          if (v <= nova) continue;
          JSONArray assets = rel.optJSONArray("assets");
          for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject as = assets.getJSONObject(i);
            if (as.optString("name").equalsIgnoreCase(ARQUIVO)) {
              nova = v;
              url = as.optString("browser_download_url");
            }
          }
        }
        if (nova == 0) throw new Exception("nenhuma versão com a etiqueta " + ETIQUETA);
      } catch (Exception e) {
        // a API do GitHub tem limite de consultas por hora (internet de celular divide o mesmo endereço com
        // muita gente); se ela recusar, pergunta pela página normal, que não tem esse limite
        try {
          nova = pelaPagina();
          url = nova > 0 ? "https://github.com/" + REPO + "/releases/download/" + ETIQUETA + nova + "/" + ARQUIVO : null;
        } catch (Exception e2) {
          nova = 0;
        }
        if (nova == 0) {
          if (pedido) UI.post(() -> r.dizer("Não consegui falar com o GitHub agora, chefe. Confira a internet e tente de novo em alguns minutos."));
          return;
        }
      }
      final int n = nova;
      final String link = url;
      UI.post(() -> {
        if (a.isFinishing()) return;
        if (n > atual && link != null) {
          pendenteUrl = link;
          pendenteVersao = n;
          pendenteDesde = System.currentTimeMillis();
          r.dizer("Versão " + n + " disponível, chefe. Eu estou na " + atual + ". Quer que eu instale?");
          new AlertDialog.Builder(a)
              .setTitle("Atualizar o ULTRON")
              .setMessage("Versão " + n + " disponível (você está na " + atual + "). Memória e configurações continuam.")
              .setPositiveButton("Instalar", (d, w) -> baixar(a, link, n, r))
              .setNegativeButton("Depois", null)
              .show();
        } else if (pedido) {
          r.dizer("Já estou na versão mais recente, a " + atual + ", chefe. Perfeição não precisa de remendo.");
        }
      });
    }).start();
  }

  /** Plano B: a página normal de lançamentos (sem limite de consultas); pega o maior número com a etiqueta. */
  private static int pelaPagina() throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL("https://github.com/" + REPO + "/releases").openConnection();
    h.setConnectTimeout(10000);
    h.setReadTimeout(20000);
    h.setRequestProperty("User-Agent", "ULTRON");
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
      String linha;
      while ((linha = br.readLine()) != null) sb.append(linha);
    }
    h.disconnect();
    Matcher m = Pattern.compile("/releases/tag/" + Pattern.quote(ETIQUETA) + "(\\d+)").matcher(sb);
    int maior = 0;
    while (m.find()) maior = Math.max(maior, Integer.parseInt(m.group(1)));
    return maior;
  }

  /** Baixa pelo gerenciador de downloads do Android e abre o instalador no fim. */
  static void baixar(Activity a, String url, int versao, Resposta r) {
    pendenteUrl = null;
    if (!a.getPackageManager().canRequestPackageInstalls()) {
      pendenteUrl = url;
      pendenteVersao = versao;
      pendenteDesde = System.currentTimeMillis();
      r.dizer("Primeiro libere \"Instalar apps desconhecidos\" para o ULTRON, chefe. Depois diga: instala.");
      try {
        a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:" + a.getPackageName())));
      } catch (Exception ignorado) {
        // a pessoa abre pelas configurações
      }
      return;
    }
    final DownloadManager dm = (DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
    final long id;
    try {
      DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url))
          .setTitle("ULTRON versão " + versao)
          .setMimeType(TIPO_APK)
          .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
          .setDestinationInExternalFilesDir(a, null, "ULTRON-" + versao + ".apk");
      id = dm.enqueue(req);
    } catch (Exception e) {
      r.dizer("Não consegui começar o download, chefe.");
      return;
    }
    final Context app = a.getApplicationContext();
    new Thread(() -> {
      long limite = System.currentTimeMillis() + 10 * 60_000L;
      while (System.currentTimeMillis() < limite) {
        int status = -1;
        try (Cursor cur = dm.query(new DownloadManager.Query().setFilterById(id))) {
          if (cur != null && cur.moveToFirst()) status = cur.getInt(cur.getColumnIndex(DownloadManager.COLUMN_STATUS));
        } catch (Exception ignorado) {
          // tenta de novo
        }
        if (status == DownloadManager.STATUS_SUCCESSFUL) {
          UI.post(() -> instalar(app, dm.getUriForDownloadedFile(id), r));
          return;
        }
        if (status == DownloadManager.STATUS_FAILED) {
          UI.post(() -> r.dizer("O download falhou, chefe. Tente de novo mais tarde."));
          return;
        }
        try {
          Thread.sleep(1000);
        } catch (InterruptedException e) {
          return;
        }
      }
      UI.post(() -> r.dizer("O download está demorando demais, chefe. Confira a internet."));
    }).start();
  }

  private static void instalar(Context c, Uri arquivo, Resposta r) {
    if (arquivo == null) {
      r.dizer("Baixei, mas não achei o arquivo, chefe.");
      return;
    }
    try {
      Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(arquivo, TIPO_APK)
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
      c.startActivity(i);
    } catch (Exception e) {
      r.dizer("Não consegui abrir o instalador, chefe. O arquivo está nos downloads.");
    }
  }

  // ---------- checagem sozinha: uma vez por dia, mesmo com o app fechado ----------
  // Acha a versão nova, baixa só no Wi-Fi e avisa com uma notificação. Quem instala é você (um toque).
  private static final int ALARME_DIARIO = 6703;
  private static final int AVISO_PRONTA = 6704;
  private static final long UM_DIA = 24 * 3600_000L;
  static final String ACAO_DIARIA = "ultron.checar_atualizacao";

  /** Uma versão achada no GitHub (versao = 0 quando não achou nada). */
  static class Ultima {
    int versao;
    String url;
  }

  /** Acha a versão mais nova com a etiqueta do app: pela API e, se ela recusar, pela página normal. */
  static Ultima buscarUltima() {
    Ultima u = new Ultima();
    try {
      JSONArray lista = new JSONArray(lerPagina(API));
      for (int k = 0; k < lista.length(); k++) {
        JSONObject rel = lista.getJSONObject(k);
        String tag = rel.optString("tag_name");
        if (!tag.startsWith(ETIQUETA) || rel.optBoolean("draft")) continue;
        int v;
        try {
          v = Integer.parseInt(tag.substring(ETIQUETA.length()));
        } catch (NumberFormatException e) {
          continue;
        }
        if (v <= u.versao) continue;
        JSONArray assets = rel.optJSONArray("assets");
        for (int i = 0; assets != null && i < assets.length(); i++) {
          JSONObject as = assets.getJSONObject(i);
          if (as.optString("name").equalsIgnoreCase(ARQUIVO)) {
            u.versao = v;
            u.url = as.optString("browser_download_url");
          }
        }
      }
      if (u.versao > 0) return u;
    } catch (Exception ignorado) {
      // a API recusou (limite de consultas): tenta pela página
    }
    try {
      u.versao = pelaPagina();
      u.url = u.versao > 0 ? "https://github.com/" + REPO + "/releases/download/" + ETIQUETA + u.versao + "/" + ARQUIVO : null;
    } catch (Exception ignorado) {
      u.versao = 0;
    }
    return u;
  }

  private static String lerPagina(String endereco) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(endereco).openConnection();
    h.setConnectTimeout(10000);
    h.setReadTimeout(15000);
    h.setRequestProperty("Accept", "application/vnd.github+json");
    h.setRequestProperty("User-Agent", "ULTRON");
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
      String linha;
      while ((linha = br.readLine()) != null) sb.append(linha);
    } finally {
      h.disconnect();
    }
    return sb.toString();
  }

  /** Marca a próxima checagem para daqui a 24 horas. */
  static void agendarDiario(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent p = PendingIntent.getBroadcast(c, ALARME_DIARIO,
        new Intent(c, Diario.class).setAction(ACAO_DIARIA),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.cancel(p);
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + UM_DIA, p);
  }

  public static class Diario extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      final Context c = contexto.getApplicationContext();
      final BroadcastReceiver.PendingResult fim = goAsync();
      new Thread(() -> {
        try {
          checarSozinho(c);
        } catch (Exception ignorado) {
          // tenta de novo amanhã
        } finally {
          agendarDiario(c);
          fim.finish();
        }
      }).start();
    }
  }

  /** Roda sozinha: avisa se já tem versão baixada e, se houver versão nova, começa o download pelo Wi-Fi. */
  static void checarSozinho(Context c) {
    SharedPreferences p = prefs(c);
    DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
    if (dm == null) return;
    int atual = versaoAtual(c);
    long id = p.getLong("atualiz_download", -1L);
    int baixando = p.getInt("atualiz_versao_baixando", 0);
    int estado = id == -1L ? -1 : estadoDownload(dm, id);
    if (estado == DownloadManager.STATUS_RUNNING || estado == DownloadManager.STATUS_PENDING
        || estado == DownloadManager.STATUS_PAUSED) return; // ainda baixando

    if (estado == DownloadManager.STATUS_SUCCESSFUL && baixando > atual) {
      if (p.getInt("atualiz_avisada", 0) != baixando) {
        avisarPronta(c, dm, id, baixando);
        p.edit().putInt("atualiz_avisada", baixando).apply();
      }
      return; // já está pronta: não baixa de novo
    }

    Ultima u = buscarUltima();
    if (u.versao <= atual || u.url == null) return;
    long novo = dm.enqueue(new DownloadManager.Request(Uri.parse(u.url))
        .setTitle("ULTRON versão " + u.versao)
        .setMimeType(TIPO_APK)
        .setAllowedOverMetered(false) // só no Wi-Fi: no dado móvel ele espera
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_HIDDEN)
        .setDestinationInExternalFilesDir(c, null, "ULTRON-" + u.versao + ".apk"));
    p.edit().putLong("atualiz_download", novo).putInt("atualiz_versao_baixando", u.versao).apply();
  }

  private static int estadoDownload(DownloadManager dm, long id) {
    try (Cursor cur = dm.query(new DownloadManager.Query().setFilterById(id))) {
      if (cur != null && cur.moveToFirst()) return cur.getInt(cur.getColumnIndex(DownloadManager.COLUMN_STATUS));
    } catch (Exception ignorado) {
      // sem resposta do gerenciador
    }
    return -1;
  }

  /** Notificação com toque: abre o instalador do Android (você confirma lá). */
  private static void avisarPronta(Context c, DownloadManager dm, long id, int versao) {
    Uri arquivo = dm.getUriForDownloadedFile(id);
    if (arquivo == null) return;
    boolean podeInstalar = c.getPackageManager().canRequestPackageInstalls();
    Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(arquivo, TIPO_APK)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    Proativo.notificar(c, AVISO_PRONTA, "Atualização pronta",
        podeInstalar ? "Versão " + versao + " baixada. Toque para instalar."
            : "Versão " + versao + " baixada. Libere \"Instalar apps desconhecidos\" e toque aqui.",
        i);
  }
}
