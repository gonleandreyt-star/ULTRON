package com.ultron.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Silêncio por pessoa: "silencia o João por 2 horas". Durante o tempo, as notificações dela não são faladas
// e as ligações dela são recusadas. Quando acaba, o Jarvis avisa e volta ao normal.
// A notificação ainda aparece na barra: o Jarvis só tira a voz e o alerta.
public class Silencio {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern SILENCIAR = Pattern.compile(U
      + "(?:silencia|silencie|bloqueia|bloqueie) (?:o |a )?(.+?) (por|ate|durante|daqui a|pelas? proxim[ao]s?) (.+?)[.!]*$");
  private static final Pattern SOLTAR = Pattern.compile(U
      + "(?:volta|volte|libera|liberte|desbloqueia|desbloqueie|tira o silencio d[oa]s?|tire o silencio d[oa]s?) (?:o |a )?(.+?)[.!]*$");
  private static final Pattern LISTAR = Pattern.compile("\\bquem (esta|ta) silenciad[oa]s?\\b|\\bsilenciados\\b");
  private static final String ACAO_FIM = "ultron.silencio_fim";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  private static JSONObject mapa(Context c) {
    try {
      return new JSONObject(prefs(c).getString("silencio_mapa", "{}"));
    } catch (Exception e) {
      return new JSONObject();
    }
  }

  private static void gravar(Context c, JSONObject m) {
    prefs(c).edit().putString("silencio_mapa", m.toString()).apply();
  }

  /** Nome em forma comparável: sem acento, sem pontuação, em minúsculas. */
  private static String limpar(String s) {
    return Abridor.normalizar(s).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
  }

  /** A pessoa está em silêncio agora? (o nome dela precisa aparecer inteiro no texto) */
  static boolean silenciado(Context c, String quem) {
    if (quem == null) return false;
    String q = " " + limpar(quem) + " ";
    long agora = System.currentTimeMillis();
    JSONObject m = mapa(c);
    for (Iterator<String> it = m.keys(); it.hasNext(); ) {
      String nome = it.next();
      if (m.optLong(nome, 0) > agora && q.contains(" " + nome + " ")) return true;
    }
    return false;
  }

  /** Ligação de um número salvo nos contatos: o nome dele está em silêncio? */
  static boolean silenciadoNumero(Context c, String numero) {
    String nome = nomeDoContato(c, numero);
    return nome != null && silenciado(c, nome);
  }

  private static String nomeDoContato(Context c, String numero) {
    if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null;
    try (Cursor cur = c.getContentResolver().query(
        Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(numero)),
        new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
      if (cur != null && cur.moveToFirst()) return cur.getString(0);
    } catch (Exception ignorado) {
      // sem contato para esse número
    }
    return null;
  }

  /** Comandos de voz. Devolve a resposta ou null se não for deste recurso. */
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala).trim();
    long agora = System.currentTimeMillis();
    Matcher m = SILENCIAR.matcher(t);
    if (m.find()) {
      String nome = limpar(m.group(1));
      if (nome.isEmpty()) return null;
      long fim = Prazo.fim(m.group(2) + " " + m.group(3), agora);
      if (fim <= agora) return "Não entendi até quando, chefe. Diga, por exemplo: silencia " + nome + " por 2 horas.";
      JSONObject mapa = mapa(c);
      try {
        mapa.put(nome, fim);
      } catch (Exception ignorado) {
        return null;
      }
      gravar(c, mapa);
      agendar(c, nome, fim);
      return "Silêncio para " + nome + " até " + quando(fim) + ", chefe. As ligações dele também serão recusadas nesse tempo.";
    }
    m = SOLTAR.matcher(t);
    if (m.find()) {
      String nome = limpar(m.group(1));
      JSONObject mapa = mapa(c);
      if (nome.isEmpty() || !mapa.has(nome)) return null; // não estava em silêncio: deixa para outro comando
      mapa.remove(nome);
      gravar(c, mapa);
      return "Liberei " + nome + ", chefe.";
    }
    if (LISTAR.matcher(t).find()) {
      JSONObject mapa = mapa(c);
      StringBuilder sb = new StringBuilder();
      for (Iterator<String> it = mapa.keys(); it.hasNext(); ) {
        String nome = it.next();
        long fim = mapa.optLong(nome, 0);
        if (fim > agora) sb.append(sb.length() == 0 ? "" : ", ").append(nome).append(" até ").append(quando(fim));
      }
      return sb.length() == 0 ? "Ninguém está em silêncio agora, chefe." : "Em silêncio: " + sb + ".";
    }
    return null;
  }

  private static String quando(long fim) {
    return new SimpleDateFormat("dd/MM 'às' HH:mm", new Locale("pt", "BR")).format(new Date(fim));
  }

  private static int codigo(String nome) {
    return 7000 + Math.abs(nome.hashCode() % 800);
  }

  /** Marca o fim do silêncio: no horário, o alarme tira o silêncio e avisa. */
  static void agendar(Context c, String nome, long fim) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent p = PendingIntent.getBroadcast(c, codigo(nome),
        new Intent(c, Fim.class).setAction(ACAO_FIM).putExtra("nome", nome),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fim, p);
  }

  /** Depois de reiniciar o celular, os alarmes somem: refaz os que ainda valem. */
  static void reagendar(Context c) {
    JSONObject mapa = mapa(c);
    long agora = System.currentTimeMillis();
    for (Iterator<String> it = mapa.keys(); it.hasNext(); ) {
      String nome = it.next();
      long fim = mapa.optLong(nome, 0);
      if (fim > agora) agendar(c, nome, fim);
      else it.remove();
    }
    gravar(c, mapa);
  }

  public static class Fim extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      final Context c = contexto.getApplicationContext();
      String nome = i.getStringExtra("nome");
      if (nome == null) return;
      JSONObject mapa = mapa(c);
      // só age se o silêncio realmente acabou (não se ele foi renovado ou tirado por voz)
      if (!mapa.has(nome) || mapa.optLong(nome, 0) > System.currentTimeMillis()) return;
      mapa.remove(nome);
      gravar(c, mapa);
      Proativo.dizer(c, "Acabou o silêncio do " + nome + ", chefe. Voltei a avisar tudo.", () -> { });
    }
  }
}
