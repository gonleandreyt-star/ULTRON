package com.ultron.app;

import android.app.Application;

// Começa antes de qualquer tela ou serviço do ULTRON: liga a caixa-preta do autoconserto.
public class UltronApp extends Application {
  @Override
  public void onCreate() {
    super.onCreate();
    Autoconserto.instalar(this);
    Lembrador.iniciar(this); // detector de esquecimento: observa a saída do Wi-Fi de casa
    Notificacoes.religar(this); // depois de atualizar, o Android às vezes esquece de ligar o leitor de notificações
    Pergunta.agendar(this);
    Ambiente.agendar(this);
    Rotina.agendar(this);
  }
}
