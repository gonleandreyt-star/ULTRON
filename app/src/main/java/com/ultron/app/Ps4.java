package com.ultron.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

// PS4: "Ultron, liga o PS4", "o PS4 está ligado?", "o que está rodando no PS4?".
// STATUS: pergunta direto ao console pela rede de casa (protocolo de descoberta do próprio PS4, porta 987):
// ligado, em repouso, e qual jogo está aberto. Não precisa de conta nem senha.
// LIGAR: o Android não deixa um app comum se passar pelo app oficial, então o ULTRON usa o PS Remote Play:
// abre, toca em "PS4" (isso acorda o console), confirma pela rede que ligou e volta. Precisa do Remote Play
// já pareado uma vez e de "Ativar ligar o PS4 pela rede" nas opções do modo de repouso do console.
public class Ps4 {
  private static final String REMOTE_PLAY = "com.playstation.remoteplay";
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final String CONSOLE = "(?:o |meu |o meu )?(?:ps ?4|play ?4|play ?station(?: 4)?|play|videogame|console)";
  private static final Pattern LIGAR = Pattern.compile(U + "(?:liga|ligue|acorda|acorde|inicia|inicie)r? " + CONSOLE + "\\b.*$");
  private static final Pattern STATUS = Pattern.compile("\\b(?:" + CONSOLE.replace("(?:o |meu |o meu )?", "")
      + ") (?:esta|ta|tá) (?:ligado|desligado|em repouso|on)\\b|\\bstatus do " + CONSOLE.replace("(?:o |meu |o meu )?", "")
      + "\\b|\\bo que (?:esta|ta) (?:rodando|aberto|passando) no " + CONSOLE.replace("(?:o |meu |o meu )?", "")
      + "\\b|\\bo que (?:eu )?(?:to|estou) jogando\\b");
  private static volatile boolean ligando = false;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (STATUS.matcher(t).find()) {
      String r = Ambiente.foraDaTela(() -> descrever(perguntar(c)), 4000);
      return r != null ? r : "Não achei o PS4 na rede, chefe. Ele está na tomada e no mesmo Wi-Fi que eu?";
    }
    if (!LIGAR.matcher(t).find()) return null;
    if (ligando) return "Já estou acordando o PS4, chefe. Paciência.";
    String estado = Ambiente.foraDaTela(() -> {
      Map<String, String> s = perguntar(c);
      return s == null ? "sumiu" : s.get("estado");
    }, 3000);
    if ("ligado".equals(estado)) return "O PS4 já está ligado, chefe. Só falta você pegar o controle.";
    if (c.getPackageManager().getLaunchIntentForPackage(REMOTE_PLAY) == null) {
      return "Para eu ligar o PS4 preciso do app PS Remote Play, chefe. Instale da Play Store, entre na sua conta, "
          + "conecte ao PS4 uma vez e no console ative: Configurações, Economia de energia, Recursos no modo de repouso, "
          + "Permanecer conectado à internet e Ativar ligar o PS4 pela rede.";
    }
    if (!Controle.ligado()) return Controle.pedirPermissao(c);
    ligando = true;
    final Context app = c.getApplicationContext();
    new Thread(() -> acordar(app)).start();
    return "sumiu".equals(estado) || estado == null
        ? "Acordando o PS4, chefe. Ele não respondeu na rede, mas vou tentar pelo Remote Play."
        : "Acordando o PS4, chefe. Te aviso quando ele abrir os olhos.";
  }

  private static void acordar(Context c) {
    try {
      Intent i = c.getPackageManager().getLaunchIntentForPackage(REMOTE_PLAY);
      i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      SystemClock.sleep(1800); // deixa o ULTRON terminar de falar
      c.startActivity(i);
      // na tela inicial do Remote Play, o botão do console se chama "PS4"
      boolean tocou = Controle.tocarQuandoAparecer(new String[0], new String[]{"PS4", "PS4 ", "PlayStation 4"}, 15000);
      long fim = SystemClock.uptimeMillis() + 75000;
      String estado = null;
      while (SystemClock.uptimeMillis() < fim) {
        Map<String, String> s = perguntar(c);
        estado = s == null ? null : s.get("estado");
        if ("ligado".equals(estado)) break;
        SystemClock.sleep(3000);
      }
      if ("ligado".equals(estado)) {
        // ligou: sai do Remote Play (o console continua ligado)
        if (REMOTE_PLAY.equals(Controle.appNaFrente())) Controle.irParaInicio();
        avisar(c, "PS4 online, chefe. Sistemas carregados. Bom jogo.");
      } else if (!tocou) {
        avisar(c, "Abri o Remote Play, mas não achei o botão do PS4. Toque nele você, chefe, que eu acompanho.");
      } else {
        avisar(c, "O PS4 não respondeu, chefe. Confira se ele está em modo de repouso, não desligado, e se a opção "
            + "de ligar pela rede está ativa.");
      }
    } catch (Exception e) {
      avisar(c, "Não consegui ligar o PS4: " + e.getMessage());
    } finally {
      ligando = false;
    }
  }

  private static void avisar(Context c, String texto) {
    Proativo.notificar(c, 5656, "ULTRON: PS4", texto, new Intent(c, MainActivity.class));
    Proativo.dizer(c, texto, () -> { });
  }

  // ---------- descoberta do PS4 na rede (porta 987, sem senha) ----------
  /** Pergunta ao PS4 como ele está. null = não achou ninguém. */
  static Map<String, String> perguntar(Context c) {
    byte[] msg = "SRCH * HTTP/1.1\ndevice-discovery-protocol-version:00020020\n".getBytes(StandardCharsets.UTF_8);
    try (DatagramSocket s = new DatagramSocket()) {
      s.setBroadcast(true);
      s.setSoTimeout(1200);
      String ip = prefs(c).getString("ps4_ip", "");
      for (int tentativa = 0; tentativa < 2; tentativa++) {
        if (!ip.isEmpty()) s.send(new DatagramPacket(msg, msg.length, InetAddress.getByName(ip), 987));
        s.send(new DatagramPacket(msg, msg.length, InetAddress.getByName("255.255.255.255"), 987));
        byte[] buf = new byte[2048];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        try {
          s.receive(p);
        } catch (SocketTimeoutException e) {
          continue;
        }
        String r = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
        Map<String, String> m = new HashMap<>();
        String[] linhas = r.split("\n");
        m.put("estado", linhas[0].contains(" 200") ? "ligado" : linhas[0].contains(" 620") ? "repouso" : "desconhecido");
        for (String l : linhas) {
          int k = l.indexOf(':');
          if (k > 0) m.put(l.substring(0, k).trim(), l.substring(k + 1).trim());
        }
        prefs(c).edit().putString("ps4_ip", p.getAddress().getHostAddress()).apply();
        return m;
      }
    } catch (Exception ignorado) {
      // sem rede
    }
    return null;
  }

  static String descrever(Map<String, String> s) {
    if (s == null) return null;
    String nome = s.containsKey("host-name") ? s.get("host-name") : "PS4";
    if ("repouso".equals(s.get("estado"))) return "O " + nome + " está em modo de repouso, chefe. Diga: liga o PS4.";
    if (!"ligado".equals(s.get("estado"))) return "O " + nome + " respondeu, mas não entendi o estado dele.";
    String jogo = s.get("running-app-name");
    return jogo != null && !jogo.isEmpty()
        ? "O " + nome + " está ligado, rodando " + jogo + ", chefe."
        : "O " + nome + " está ligado, na tela inicial, chefe.";
  }
}
