package com.ultron.app;

import android.Manifest;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

// DETECTOR DE ESQUECIMENTO: "me avisa se eu esquecer o fone" (com o fone conectado) e "essa é minha casa" (no Wi-Fi
// de casa). Fora de casa, se o fone (ou relógio, caixinha, qualquer Bluetooth registrado) desconectar e não voltar em
// 30 segundos, ele avisa na hora: "esqueceu o fone?". Saindo de casa (o Wi-Fi de casa caiu) sem o fone conectado,
// ele pergunta se você não esqueceu. "Para de vigiar o fone", "o que você vigia?".
public class Lembrador {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern VIGIAR = Pattern.compile(U + "(?:me avisa|me avise|me lembra|me lembre|avisa|vigia|vigie|"
      + "cuida|cuide)(?: se eu| quando eu| caso eu)? (?:esquecer|perder|deixar)? ?(?:o |a |do |da |meu |minha )*(?:fone|fones|"
      + "relogio|smartwatch|caixinha|caixa de som|bluetooth|aparelho)\\b.*$|" + U + "(?:lembra|vigia|cuida) do meu (?:fone|relogio|aparelho)\\b.*$");
  private static final Pattern CASA = Pattern.compile(U + "(?:essa|esta|aqui) (?:e|eh) (?:a )?minha casa[.!]*$|" + U
      + "(?:esse|este) (?:e|eh) o wi-?fi de casa[.!]*$");
  private static final Pattern PARAR = Pattern.compile(U + "(?:para|pare|deixa|deixe) de vigiar (?:o |a |meu |minha )*\\w+[.!]*$|"
      + U + "esquece (?:o |a |meu |minha )*(?:fone|relogio|aparelho)[.!]*$");
  private static final Pattern STATUS = Pattern.compile("\\b(o que voce (esta )?vigia(ndo)?|quais aparelhos voce vigia)\\b");

  private static volatile String wifiAtual = null;
  private static volatile boolean iniciado = false;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  private static Set<String> conjunto(Context c, String k) {
    String s = prefs(c).getString(k, "");
    return s.isEmpty() ? new HashSet<>() : new HashSet<>(Arrays.asList(s.split("\n")));
  }

  private static void guardar(Context c, String k, Set<String> s) {
    prefs(c).edit().putString(k, String.join("\n", s)).apply();
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (STATUS.matcher(t).find()) {
      Set<String> itens = conjunto(c, "lemb_itens");
      String casa = prefs(c).getString("lemb_casa", "");
      if (itens.isEmpty()) return "Não estou vigiando nenhum aparelho, chefe.";
      return "Vigio: " + String.join(", ", itens) + (casa.isEmpty() ? ". Ainda não sei qual é o Wi-Fi de casa." : ". Casa: Wi-Fi " + casa + ".");
    }
    if (PARAR.matcher(t).find()) {
      if (conjunto(c, "lemb_itens").isEmpty()) return null;
      guardar(c, "lemb_itens", new HashSet<>());
      return "Parei de vigiar seus aparelhos, chefe. Se perder, a culpa é sua.";
    }
    if (CASA.matcher(t).find()) {
      String w = wifiAgora(c);
      if (w == null) return "Não consegui ver o nome do Wi-Fi, chefe. Conecte no Wi-Fi de casa, deixe a localização ligada e peça de novo.";
      prefs(c).edit().putString("lemb_casa", w).apply();
      return "Anotado: Wi-Fi " + w + " é a sua casa. Quando você sair, eu confiro se está levando tudo.";
    }
    if (!VIGIAR.matcher(t).find()) return null;
    if (Build.VERSION.SDK_INT >= 31 && c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
      if (c instanceof android.app.Activity)
        ((android.app.Activity) c).requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 41);
      return "Preciso ver seus aparelhos Bluetooth, chefe. Autorize e peça de novo, com o fone conectado.";
    }
    Set<String> conectados = conjunto(c, "lemb_conectados");
    if (conectados.isEmpty()) return "Ainda não vi nenhum aparelho conectar, chefe. Desligue e ligue o Bluetooth do fone, espere conectar e me peça de novo.";
    Set<String> itens = conjunto(c, "lemb_itens");
    itens.addAll(conectados);
    guardar(c, "lemb_itens", itens);
    boolean semCasa = prefs(c).getString("lemb_casa", "").isEmpty();
    return "Vigiando: " + String.join(", ", conectados) + ". Se desconectar longe de casa, eu te aviso na hora."
        + (semCasa ? " Quando estiver no Wi-Fi de casa, diga: essa é minha casa." : "");
  }

  // ---------- Bluetooth: conectou / desconectou ----------
  public static class Bt extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      Context c = contexto.getApplicationContext();
      String acao = i.getAction();
      BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
      if (d == null) return;
      String nome;
      try {
        nome = d.getName();
      } catch (SecurityException e) {
        return;
      }
      if (nome == null || nome.trim().isEmpty()) return;
      Set<String> conectados = conjunto(c, "lemb_conectados");
      if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(acao)) {
        conectados.add(nome);
        guardar(c, "lemb_conectados", conectados);
      } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(acao)) {
        conectados.remove(nome);
        guardar(c, "lemb_conectados", conectados);
        if (!conjunto(c, "lemb_itens").contains(nome) || emCasa(c)) return;
        PendingResult fim = goAsync();
        new Thread(() -> {
          SystemClock.sleep(30000); // deu tempo de reconectar?
          if (!conjunto(c, "lemb_conectados").contains(nome) && !emCasa(c)) {
            avisar(c, "Chefe, o " + nome + " desconectou e não voltou. Esqueceu ele em algum lugar?");
          }
          fim.finish();
        }).start();
      }
    }
  }

  // ---------- Wi-Fi: saindo de casa ----------
  /** Começa a observar o Wi-Fi (chamado pelo Controle, que fica sempre ligado). */
  static void iniciar(Context contexto) {
    if (iniciado) return;
    final Context c = contexto.getApplicationContext();
    ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
    if (cm == null) return;
    try {
      NetworkRequest pedido = new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
      cm.registerNetworkCallback(pedido, new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network n) {
          String w = wifiAgora(c);
          if (w != null) wifiAtual = w;
        }

        @Override
        public void onLost(Network n) {
          String antes = wifiAtual;
          wifiAtual = null;
          String casa = prefs(c).getString("lemb_casa", "");
          if (antes == null || casa.isEmpty() || !antes.equals(casa)) return;
          Rotina.saiu(c); // aprende a que horas você costuma sair
          saiuDeCasa(c);
        }
      });
      iniciado = true;
      wifiAtual = wifiAgora(c);
    } catch (Exception ignorado) {
      // sem observar o Wi-Fi
    }
  }

  private static void saiuDeCasa(Context c) {
    Set<String> itens = conjunto(c, "lemb_itens");
    if (itens.isEmpty()) return;
    Set<String> faltando = new HashSet<>(itens);
    faltando.removeAll(conjunto(c, "lemb_conectados"));
    if (faltando.isEmpty()) return;
    avisar(c, "Chefe, saindo de casa sem o " + String.join(" e o ", faltando) + "? Não está conectado.");
  }

  /** Está vigiando algum aparelho? */
  static boolean vigiando(Context c) {
    return !conjunto(c, "lemb_itens").isEmpty();
  }

  private static boolean emCasa(Context c) {
    String casa = prefs(c).getString("lemb_casa", "");
    String w = wifiAtual != null ? wifiAtual : wifiAgora(c);
    return !casa.isEmpty() && casa.equals(w);
  }

  @SuppressWarnings("deprecation")
  private static String wifiAgora(Context c) {
    try {
      WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
      if (wm == null) return null;
      WifiInfo wi = wm.getConnectionInfo();
      if (wi == null) return null;
      String s = wi.getSSID();
      if (s == null || s.contains("unknown ssid") || s.isEmpty()) return null;
      return s.replace("\"", "");
    } catch (Exception e) {
      return null;
    }
  }

  private static void avisar(Context c, String texto) {
    Proativo.notificar(c, 4949, "ULTRON: esqueceu algo?", texto, new Intent(c, MainActivity.class));
    Proativo.dizer(c, texto, () -> { });
  }
}
