package com.ultron.app;

import android.app.Application;

// Começa antes de qualquer tela ou serviço do ULTRON: liga a caixa-preta do autoconserto.
public class UltronApp extends Application {
  @Override
  public void onCreate() {
    super.onCreate();
    Autoconserto.instalar(this);
  }
}
