# R9 — rota cromática do vídeo frontal

O R9 mantém **Tardio 1** como controle UHD60 e acrescenta observação. A presença de um ramo de gama no Snapchat justifica medir sua ativação. Para justificar uma intervenção na Samsung, ainda falta demonstrar onde a diferença aparece e se o ramo realmente opera no vídeo sem lente.

## Identidade e evidência

O PR [#4](https://github.com/igorcv88/SamsungCameraEnhancer/pull/4) estava aberto em `experiment/front-video-color-r7`, HEAD R8 `b83c36120f47feac4dec1a84daa08dd0b14946beedcb37a0a10bea42f36a0b51`, com o [CI R8 aprovado](https://github.com/igorcv88/SamsungCameraEnhancer/actions/runs/47369552308). A licença e os avisos de terceiros permanecem como no R8. Usei o pacote extraído entregue no workspace. Os ZIPs externos listados pelo README não estavam disponíveis como arquivos ZIP, então identifiquei diretamente os APKs extraídos.

| Artefato | SHA-256 |
| --- | --- |
| Samsung Camera 17.0.00.43 | `d17acc4619c56d3c17c0f48131f2faf81935c5a4dcbf68c0ff3eaea7fdd92617` |
| Snapchat 14.30.0.39 Beta base | `f9b88179d95a07dbb24f202606edabbf79d9c732ddd33c562153140116cd7e4e` |
| Snapchat split ARM64 | `534416d4ba2c9baffd3b760a6e582011771549943943ef110dfaace0e5fdfa74` |
| Samsung `libcamera_effect_processor_jni.so` | `5ce28c5b080935c84798c868307f77e718b30475c98e915ba122655de5caae18` |
| Snapchat `libcamplat+` ARM64 | `1c8eff5fdf5b003eaf4feaf0ea3ac339aac797e524044f7e66bfb03bfa0c7308` |

## Quatro shaders identificados byte a byte

O vertex coincide com o recurso bruto. Para cada fragment, inserir a linha `#define EXTERNAL_OES_VIDEO_TEXTURE\n` imediatamente depois de `#version 100\n` reproduz exatamente o tamanho e o SHA-256 do R8. O token `sampler2D` faz parte do outro ramo de pré-processamento.

| SHA-256 R8 | Recurso | Operação demonstrada pelo código |
| --- | --- | --- |
| `41fdbe3476a4d628cae71ff8d080d3ca9debe93b45b1e453fcff07f681e41988` | `res/_-N.glsl` | Dois `mat4` transformam a posição e as coordenadas de textura. |
| `d2c3bdc11ab73285432bb49f03e517a97082e5a72213497c01c777c204c8f20d` | `res/1QG.glsl` | Com `uIsLowLightOn=true`, calcula `pow(rgb, 0.667)`. Com false, preserva RGB. Ambos os caminhos produzem alfa 1. |
| `7f2978942eeaa529c7348b2e006da19943e53e55982c3a353366a7974f785bcc` | `res/rlc.glsl` | Amostra OES e encaminha RGBA. |
| `68fad1d9fea2e16e5ee910697f30ecd8b92bf9170a38b9e83928d262ecc3612a` | `res/27E.glsl` | Preserva RGB e escolhe alfa entre o da textura e 1 via `uEnableAlpha`. |

No R8, linhas 2260–2265, o programa 3 associa vertex e baixa luz na thread que cria uma janela sobre a superfície de prévia `591e388`. Os programas 6 e 10 associam os outros fragments nas linhas 2371–2385. A entrada do encoder original `b9a759f` aparece na janela EGL `17407f0` (2830–2831). A sequência de criação e link deixa em aberto os programas desenhados em ambas as janelas. A gama é uma hipótese concreta para sombras e meios-tons, ainda dependente da rota e do valor do uniform. Os dois fragments sem mudança RGB podem receber uma textura já transformada. O shader independente `assets/camera.frag.glsl` é pass-through e tem 291 bytes.

## Caminhos e limites

- **Samsung.** JADX direto confirmou `d9.s.g()` preparando MediaRecorder e chamando `setInputSurface(this.g)`, e `d9.s.m()` chamando `start()`. JADX direto mostrou ainda que `d9.t.accept` chama `m()` e, sob condição de roteamento, envia a mesma superfície de gravação a um dos controladores de efeito. Isso explica por que observar apenas `getSurface()` deixava uma lacuna. JADX via REA confirmou `p8.e0.j(int, Handler)` criando `SecEffectProcessor`, configurando uma SurfaceTexture e selecionando um perfil de faixa, e `p8.j0.h(int, FilterParameter)` aplicando efeito condicionado ao estado do processador. Ghidra via REA confirmou que `JNI_OnLoad` registra a tabela JNI para `SecEffectProcessor` e carrega `libsecimaging_pdk.camera.samsung.so` dinamicamente. O PDK não consta do APK. A biblioteca JNI importa `ANativeWindow_fromSurface`, EGL e GLES. Essas funções estabelecem capacidade de renderizar nativamente. A passagem da superfície UHD60 por esse processador fica para a correlação física.
- **Snapchat.** JADX via REA mostrou `SCameraEffectProcessor.initialize(SProcessorConfig)` validando disponibilidade, armazenando contexto e instalando callbacks. O R8 registra inicialização e parâmetros de SDK com HDR, Super Night e VDIS desativados para a sessão de vídeo. A biblioteca `libcamplat+` importa EGL, GLES e contém símbolos de conversão YUV para BGR. O alcance desses símbolos na sessão capturada continua desconhecido. O elo comprovado é a identidade Java entre entrada MediaCodec e janela EGL, em uma sessão cuja saída Camera2 PRIVATE 2560×1440 tem outra identidade.
- **Sessão e matrizes.** O R8 indexa `b70e614` Samsung, stream UHD PRIVATE com use case `0x410000`, e `916c579` Snapchat, stream PRIVATE 2560×1440 com use case 0. Ambas as configurações têm faixa dinâmica STANDARD, capture intent de sessão 1 e AE [15,30]. Os resultados Samsung em gravação têm intent 3, AE [60,60] e frameDuration de 16,735756 ms. Os resultados Snapchat próximos ao encoder têm intent 1, AE [15,30] e frameDuration de cerca de 33,36 ms. Os valores de dataspace `0x08c20000` e `0x10c10000` pertencem a pontos diferentes da cadeia. Uma comparação de sinalização precisa dos MP4 originais. Os vetores públicos de correção e `transformSwIsp` são resultados variáveis por frame. O `mat4` recuperado do shader tem outra função. A comparação do R8 não isola a matriz das diferenças de cena, stream, cliente, ISP ou conversão da textura OES. Falta evidência de um controle de matriz gravável que preserve UHD60.

Evidência REA retida nesta análise estática:

- APK Samsung `ev_9939e92e1a91e8716a55a833748adb3cca044cd763e8f8681d24b5bc6ebda980`.
- `p8.e0.j` `ev_b04d8295536969a7846b4fb7c271a64dda6931e26dd9fdddff6235e165884b04` e `p8.j0.h` `ev_b925b12c01ff038dd241372501fbe1c8308e23b4e78af9f0f1a41c47a6b7e1f0`.
- Inicialização do SDK Snapchat `ev_5053c7f8700039023e3efdeff87c2dbfc79f23ee7c748e4fa1b7a39cec910fb5`.
- Registro e carregamento JNI Samsung `ev_7e452e81850238e4ddaf6906034396f99e3f040c8c45a9f547ffb52c570e0e92`. A importação headless direta atingiu seu limite de análise, portanto ela tem cobertura parcial.

## Coleta física mínima

1. Para reproduzir esta rodada use o **Galaxy S25 Ultra do R8**. Abra a coleta em Termux antes de iniciar os apps.

   ```sh
   su -c "logcat -b main -v threadtime -T 1 SCEAudit:I '*:S'" > /sdcard/Download/SCE_R9.txt
   ```

2. Faça force-stop antes de cada app. Grave cerca de dez segundos no Snapchat frontal sem lente e na Samsung frontal **Tardio 1, UHD60 SDR HEVC**, mantendo luz e enquadramento iguais. Use uma cena com sombras e uma região clara de referência. Preserve os dois MP4 originais para examinar cadência, bitrate e sinalização de cor. Acrescente um único par com luz reduzida somente se a primeira coleta mostrar o programa de baixa luz com valor observado 0 e a aparência motivar testar sua ativação.
3. Em Snapchat, junte `encoder_surface`, `egl_window` e `gl_swap_programs` pelo processo e pelas superfícies. Cada item no último evento registra `programa/valor`. O observador consultou o programa ativo e o framebuffer zero do driver após um draw Java, e consultou `uIsLowLightOn` no programa ativo (0, 1 ou −1 se indisponível). Cruze o contexto e programa com `shader_attach` e `shader_source`. Um valor 1 no programa de baixa luz junto à janela do encoder é evidência a favor da hipótese de gama nessa etapa. Um valor 0 ou pass-through na janela do encoder desloca a investigação para a textura de entrada ou outra etapa, dentro da cobertura da amostra. O R9 registra até três swaps por janela e fase de encoder, com até 24 tentativas de consulta por fase. A criação de uma entrada de encoder rearma a amostragem da prévia. Draws em framebuffer intermediário, JNI, chamadas não interceptadas, falhas GL sem exceção Java e valores ausentes limitam as conclusões. Os hashes de identidade são locais ao processo.
4. Na Samsung, compare `persistent_encoder_surface`, `recorder_set_surface`, `session_output` e `samsung_effect`. A mesma superfície ligada ao recorder e ao output Camera2 favorece rota direta. Se estiver só na saída do processador, procure a superfície de entrada do processador no output Camera2. Confirme também a cadência no sensor e no MP4. Um teste traseiro curto pode fechar a verificação física ainda pendente de HEVC/estabilização da traseira.

O observador delimita dados a metadados numéricos, hashes e identidades Java. Os hooks de draw e swap são exclusivos do Snapchat. Não há leitura de pixels, mudança de perfil ou edição de request, shader, uniform ou superfície.
