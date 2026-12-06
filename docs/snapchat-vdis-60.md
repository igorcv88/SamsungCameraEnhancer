# Snapchat frontal com VDIS e cadência experimental

A primeira etapa do PR instalava o aplicativo **Snapchat Capture Experiment** (`com.igorcv88.snapchatcapture`). A configuração é própria e o provedor só aceita o UID e o pacote verificados do Snapchat ou o aplicativo que possui a preferência. A variante normal continua selecionável sem `-PSNAP_EXPERIMENT=true`. O APK experimental tem escopo LSPosed apenas em `com.snapchat.android`.

A versão unificada usa **Camera Enhancer** (`com.igorcv88.samsungcameraenhancer`). Abra **Apps → Snapchat** para escolher o perfil. Desative o módulo Snapchat Capture Experiment antigo no LSPosed antes de habilitar o Camera Enhancer para Snapchat. A escolha anterior do Snapchat pertencia ao pacote antigo e precisa ser refeita. As seções abaixo registram também a evolução dos builds anteriores.

## Decisões de implementação

- **Snapchat original** registra a rota existente para comparação.
- **30 FPS + VDIS Samsung** troca a escolha ON/OFF em `y5k0.A` antes da deduplicação do aplicativo e somente para builders rastreados até a câmera frontal. `lgo0.e` primeiro passa pela condição de suporte, depois escolhe o enum com base na configuração do app. O R10 mostrou `OFF` nesta chamada, o que confirma que a condição de suporte foi percorrida para aquela sessão. O tratamento mantém `SCameraCaptureProcessor.setCameraConfigParameter` e seu delegador Samsung, conserva o EIS público de `kdh0.e` e deixa os perfis e dimensões originais ao SDK. A margem e o crop resultantes devem ser medidos no dispositivo. O dump frontal anuncia somente OFF para o EIS público e margem VDIS de característica 0, portanto nenhum deles estabelece que VDIS proprietário esteja funcional.
- **60 FPS + VDIS desligado** seleciona OFF na mesma fronteira do SDK. O perfil restringe a seleção a FHD neste firmware. Em `ed8.run` caso 0, substitui temporariamente a dimensão QHD do `BufferedVideoRecordingTask` pela dimensão FHD de mesma proporção, que é consumida pelo alocador PRIVATE e pela negociação com `fn9.c`. Preserva usage, quantidade de buffers, dimensões das saídas auxiliares e processamento da textura. Só solicita AE [60,60] para sessão regular SDR frontal com o reader identificado em 1920×1080, suportado pelo mapa da câmera. Quando disponível, a consulta Camera2 de combinação precisa aceitar os parâmetros. Sessões rejeitadas mantêm os parâmetros de cadência originais; a dimensão PRIVATE já escolhida pelo perfil pode estar em FHD. Requisições repetidas têm seus metadados copiados antes da alteração. `l601.a`, que grava a faixa no mapa de controle do app, acompanha o valor após o admissionamento da sessão. O encoder HEVC original em 1920×1080, superfície e 8 Mbps só muda a taxa solicitada após sequência recente de timestamps de sensor de ~16,7 ms para essa saída. Os timestamps de apresentação continuam sendo produzidos pelo Snapchat.

A Galeria fornecida pelo usuário mostra exportação **1440×2560, HEVC/AAC, 30 FPS**. O R10 mede outra fronteira, encoder original **1920×1080 HEVC, 30 FPS, 8 Mbps**, a partir de um reader PRIVATE 2560×1440. No dump da câmera 1, a duração mínima anunciada é **33.333.333 ns** para PRIVATE 2560×1440 e 3840×2160, e **16.666.666 ns** para PRIVATE 1920×1080. Existem tamanhos 60 maiores com outra proporção. FHD é o primeiro candidato de 16:9 que cabe na cadência anunciada e coincide com o encoder conhecido. A combinação completa pode continuar limitada por saídas YUV, JPEG ou RAW, ou por uma escolha de modo do sensor. A consulta de configuração tampouco comprova quadros efetivos. Uma rejeição ou cadência medida abaixo de 60 deve orientar o próximo braço. Remover saídas auxiliares ou ativar sessão de alta velocidade exigiria verificar os requisitos do SDK e do app.

O R10 ligou captura PRIVATE e renderização por timestamp e identidade da textura. Ghidra confirmou em `libsnap_egl_ext.so` o caminho HardwareBuffer → EGLImage → GL_TEXTURE_EXTERNAL_OES. JADX confirmou que `o78.onImageAvailable` pode descartar imagens, mantém fila e agenda render com Handler, e que `kh00.j` importa o buffer na textura. O módulo mantém essas etapas. Se os frames de sensor estiverem a 60 e a cadência cair depois, os contadores de reader, EGL da janela do encoder e PTS do codec localizam a fronteira. O exportador permanece original. O módulo não duplica frames e preserva os campos cromáticos do encoder. Exposição de 33 ms não cabe a 60 FPS e a avaliação cromática precisa da cena física.

Evidências REA/JADX: `ed8.run` `ev_61577da96a7dc905a782c5b356f3a26e7ba5df48455be616032b76e6c1218aa9`, `ddn0` `ev_3b240f6874bc3b2900ca92f712d92227baf3a197fa706c97d4044e41d1591494`, `lgo0.e` `ev_b387251067e2997b88504d3b5f0193dd962286deb96cee400675e461d82fa39f`, `l601.a` `ev_887285e9136cae5e7c89fe3e3e9b009751706fa594a7516804aad28adf38b2e9`, delegação VDIS `ev_b1b0c17692d5e012c391a785f1b94479fa49a18a23f7701f13ccbd765f099e63`, fila/agenda `ev_54a309ea888849c842b95fa082fda0e57f969a60071da6860e47d2b109e51ac4` e importação OES com Ghidra `ev_cab83b6e79d90adfa1d6ee7e466dc84da74ab3fd71b2a18dd9d0962c6b917306`. O guard valida modelo SM-S938B, Android 37, firmware S938BXXUCDZIF e versão 323222 com o SHA-256 conhecido da base.

## Coleta em uma sessão física

Instale o APK assinado e ative seu escopo Snapchat. Se o APK Samsung estiver instalado, desative apenas o escopo Snapchat nele para evitar auditoria duplicada. Selecione cada perfil e force a parada do Snapchat antes de abrir. Execute na mesma luz, com uma região neutra e cor de referência, segurando por alguns segundos e depois realizando movimento comparável. Guarde o arquivo exportado em cada perfil.

```sh
su -c "logcat -b main -v threadtime -T 1 SCESnap:I SCEAudit:I '*:S'" > /sdcard/Download/SCE_Snap.txt
```

- Para VDIS, exija `sdk_vdis original=VIDEO_VDIS_MODE_OFF requested=VIDEO_VDIS_MODE_ON`, leia os resultados proprietários, compare crop e verifique redução de movimento no vídeo mantendo ~30 FPS.
- Para 60 FPS, procure `reader_dimensions_requested`, `fps_session_configured` e `sensor_60_confirmed`. Compare timestamps de sensor, contadores do reader, PTS EGL da janela ligada ao encoder e PTS de saída do codec. No arquivo, meça resolução, timestamps de quadros, cadência distinta, sincronismo e sinalização de cor. Um encoder a 60 com duplicatas, ou um exportado a 30, não atende ao objetivo.
- Combine 60 FPS e VDIS somente após observar cada mecanismo isolado. Se o SDK exigir a escolha de uma margem, crop ou configuração de stream para o modo ON, teste essa negociação como uma variável própria antes de alterar os dois mecanismos juntos.

Referências de API usadas na análise de suporte e cópia de configuração. [CameraDevice](https://developer.android.com/reference/android/hardware/camera2/CameraDevice) · [CameraDeviceSetup](https://developer.android.com/reference/android/hardware/camera2/CameraDevice.CameraDeviceSetup) · [MediaFormat](https://developer.android.com/reference/android/media/MediaFormat)

## First physical test and late cadence probe

The FPS arm selected PRIVATE FHD but the fixed-60 initial session query was rejected twice (SCE_Snap.txt lines 2083 and 2520). The original session then ran at about 30 FPS and encoder 60 was correctly skipped (line 3472). The next opt-in probe preserves stock session parameters when the candidate is rejected or the query is unavailable, arms only upon the original session's onConfigured, and requests [60,60] on copied repeating requests targeting the identified FHD reader. This does not force a rejected session configuration. The HAL may still reject or clamp the repeating request; no automatic encoder promotion without the existing measured sensor confirmation. Check fps_session_initial_rejected fallback=late_only, fps_session_configured, actual sensor timestamps and codec cadence. If the late path is rejected or remains 30, stop this approach and isolate the auxiliary YUV/JPEG/RAW topology with REA. VDIS ON was sent and returned videoVdisMode=1/videoMode=10, but no margin was reported and no perceptible stabilization occurred. Do not equate the flag with functioning VDIS. No new stabilization mutation in this commit.

## Pending cross-branch work after R14

R2 contains two START build records and duplicate metadata observers in the same Snapchat PID (R2 lines 3 and 107, and repeated codec configure/result records). Both APKs were scoped to Snapchat. This commit shares an observer-install marker across module classloaders to prevent duplicate generic audit hooks after both updated APKs are installed. The dedicated SnapExperiment mutation/cadence path remains independent; no claim that duplicate logging caused HD resolution or stabilization failure.

Snapchat: AE [60,60] reached the request and result after the late-only path, but sensor frameDuration remained 33333333 ns and reader/EGL/codec remained ~30 fps. Actual topology lines 969–972: PRIVATE 1920x1080, YUV 2560x1440, BLOB/JPEG 2560x1440, RAW10 4000x3000. Original camera 1 capability dump in SamsungCamera_Audit.zip, android.scaler.availableMinFrameDurations: PRIVATE 1920x1080=16666666 ns; YUV 2560x1440=33333333 ns; BLOB 2560x1440=33333333 ns; RAW10 4000x3000=33333333 ns. The observed topology therefore does not advertise 60 FPS across all outputs. Investigate and correct negotiation of auxiliary outputs in the original SDK/app path; preserve photo/lens/export consumers. Do not just write AE60 again or force encoder metadata. VDIS ON reached the SDK but no margin or physical benefit; the active SCameraEffectProcessor route did not demonstrate functioning SCameraVideoVDISProcessor negotiation. Investigate actual margin/crop and processor choice. User reports HD option exports FHD with VDIS30, and original profile can export QHD. The R2 VDIS30 reader is QHD but the primary encoder is FHD (lines 3112, 3155); R10 also had FHD primary encoder, so current evidence cannot identify the export downgrade or prove its cause. Trace native quality selection, any Handsets interaction, SVideoProfile and final muxer; preserve chosen resolution and color. No speculative dimension/VDIS mutations in this commit.

Samsung: verify R15 one-shot alignment in multiple consecutive videos and photo opt-in. Further Work priority: UniHAL selfie-tone condition (R14 full line 7574), actual stream-use-case/HAL admission, and preserve native photo JPEG quality. Do not broaden to Pro, Expert RAW, portrait or rear.

## R3 — negociação, VDIS e diagnóstico da exportação

Base da main: `61fffe1faa9ce80ebd3579731160f26ab211f8b78e11b8ccc47a0bc53d09ed8c`. A série R3 altera apenas o código executado pelo módulo Snapchat e este relatório. O perfil de referência continua sendo **Snapchat original**. O perfil **Roteamento VIDEO_RECORD** é independente dos perfis R2, que continuam disponíveis para reproduzir as medições anteriores.

### Sessão da câmera frontal

| Saída no R2 | Use case | Mínimo anunciado no tamanho | Evidência sobre a finalidade |
| --- | ---: | ---: | --- |
| PRIVATE 1920×1080 | 0 | 16.666.666 ns | Reader que entrega o HardwareBuffer ao caminho gráfico do Snapchat |
| YUV 2560×1440 | 131072 | 33.333.333 ns | Reader auxiliar observado durante inicialização do EffectProcessor |
| JPEG 2560×1440 | 131072 | 33.333.333 ns | Reader auxiliar compatível com saída de foto |
| RAW10 4000×3000 | 131072 | 33.333.333 ns | Reader auxiliar. É o único tamanho RAW10 anunciado pela câmera 1 |

Em JADX, `ego0.a` envolve as superfícies do Snapchat em `SOutputConfiguration(surface, 0)` e passa a lista para `SCameraCaptureProcessor.createSessionConfiguration`. O valor 131072 aparece depois dessa fronteira. `i5n0.e` e `csn0.a` passam callbacks pelo SDK antes de enviar, respectivamente, request repetido e captura pontual. `ndf0.invoke` também chama uma captura especializada do SDK. O R10 registrou a criação dos três readers junto ao EffectProcessor mesmo com Super Night desligado. A presença na configuração estabelece que os streams foram negociados. O teste de alvos é necessário para saber quais recebem requests enquanto o vídeo, a fotografia e as lentes estão em uso. A ausência de um alvo nas amostras Java ainda deixa em aberto pedidos internos do delegador e restrições impostas pela configuração.

O mapa público individual admite YUV e JPEG FHD a ~60 fps. Redimensionar esses readers muda a fotografia e exige acompanhar os consumidores do SDK. RAW10 não tem tamanho alternativo nessa câmera. Se RAW10 for exclusivo da fotografia, a próxima hipótese testável é uma configuração de vídeo separada, restaurando a sessão de foto junto à transição do aplicativo. A janela de reconfiguração, os callbacks e os consumidores de lentes precisam ser identificados antes dessa mudança. Uma repetição atingindo apenas o PRIVATE pode continuar limitada pelos streams já configurados.

A tabela proprietária `samsung.android.scaler.availableVideoConfigurations` da câmera 1 (dump do handoff, linhas 6862–6913) contém FHD60 e UHD60, além de 3840×1644 a 60. QHD aparece a 30. Os dois últimos campos valem 25 e 0 em FHD60, e 0 e 0 em UHD60. A semântica desses campos depende do parser Samsung. O UHD60 efetivo esteve presente na Samsung nativa, com sessão e saída MediaRecorder diferentes. R15 também registrou a aplicação de use case 3 à superfície UHD nativa. Transferir a seleção de modo do sensor, o shooting mode ou o perfil UHD para uma combinação que inclui PRIVATE, YUV, JPEG e RAW precisa de evidência do HAL nessa combinação. A consulta de configuração pode omitir parâmetros de sessão conforme as capacidades e o target SDK do aplicativo. [CameraDevice](https://developer.android.com/reference/android/hardware/camera2/CameraDevice#isSessionConfigurationSupported(android.hardware.camera2.params.SessionConfiguration))

### Braço independente VIDEO_RECORD

O braço só admite câmera 1, dispositivo/APK/firmware conhecidos, sessão regular SDR e a configuração original de quatro saídas com PRIVATE QHD individual, YUV/JPEG QHD e RAW10 4000×3000. Exige VIDEO_RECORD anunciado e consulta positiva para a combinação com a alteração. O HAL pode rejeitar essa combinação mesmo anunciando o use case. O hook entrega a configuração original ao Camera2 se a consulta rejeitar, estiver indisponível ou a topologia diferir. A resposta do Camera2 aparece como `video_record_route_configured`, `video_record_route_configure_failed` ou `video_record_route_dispatch_failed`.

A alteração usa cópias das configurações, conserva o espaço de cor de sessão e mantém a identidade das superfícies dos quatro consumidores. A troca de use case ocorre exclusivamente na saída PRIVATE. AE, parâmetros VDIS e qualidade solicitada pelo aplicativo conservam os valores originais nesse braço. O R10 mostrou que `kh00.j` importa o buffer da fila de `o78`, e Ghidra confirmou o caminho da extensão nativa para EGLImage/OES. A continuidade funcional desse caminho e os valores de dataspace após a alteração dependem dos buffers devolvidos pelo HAL. A exportação QHD e a estabilidade de foto e lentes também dependem da coleta física.

### VDIS nativo

`pfo0.b` monta `SProcessorConfig` com contexto, dispositivo, ID e tamanho da foto. O tipo também admite tamanho e superfície de prévia. Essa é a rota `SCameraEffectProcessor` registrada nas coletas. O flag em `y5k0.A` altera o parâmetro dessa rota. O R2 confirmou `videoVdisMode=1` e `videoMode=10` nos resultados e não mostrou margem ou melhora perceptível.

O SDK dentro do APK também inclui a fábrica que alcança `SCameraVideoVDISProcessor`, com inicialização `SVideoConfig` e caminho próprio de callback, sessão e request. O delegador `SemVDISProcessor10_3` envia o ID 6 e serializa `SVideoProfile` como `formato_largura_altura_fpsMin_fpsMax` para `com.samsung.android.sep.camera.video.SemVDISProcessor`, classe do framework. O delegador da captura usa outra classe do framework e preserva o tipo de stream recebido do aplicativo. `SCamera.getSupportedVideoProfiles` depende do gate de recurso e do delegador Samsung. A busca de invocações diretas na base Snapchat localizou a rota EffectProcessor. A seleção da rota VDIS de vídeo pelo aplicativo segue sem chamada direta identificada. O hook R3 registra a inicialização se ela ocorrer. O contrato do delegador efetivo no firmware, dimensões de entrada e saída, margem, crop, buffers e alimentação por sensores de movimento ainda precisam ser observados em execução. O perfil VDIS30 continua sendo a sonda do flag no EffectProcessor. O dump registra tags de `uniplugin_vdis` para estado de movimento, crop e frames processados. A tabela de tags estabelece os nomes disponíveis, e a publicação dos valores depende do caminho ativo. A apreciação de estabilidade depende de comparar movimento na imagem exportada sob a mesma trajetória.

Referências REA/JADX: inventário Snapchat `ev_447636ba84b580cdaf6d0b38c4eb85cd62026167096c70c63e146648e437b7e6`, `SProcessorConfig` `ev_9a1190c474f29fd0056bb88d428cf4fade44766557d15f986a10e7417f48882f`, `SVideoConfig` `ev_f41ae9d4ab6fd77926d812e2e2d3869af22ac6a0cd2b55bd6fb570bc235ad2a6`, processador VDIS `ev_b3a5b53f41c75a696cb61b8a9c27ee2ee7eb8869963a7d23d0eae4747b2839b7`. Ghidra: JNI `native_bindToTexture` `ev_27b24c1179a080a78b07e7236462b0f980e83f9fdbd6046385257d0baa24a472`, e análise anterior da importação OES citada acima.

### HD, encoder e arquivo

- **Captura:** PRIVATE QHD no controle histórico e no VDIS30 do R2. PRIVATE FHD no braço de cadência R2.
- **Encoder na gravação:** o R8 e o R10 mostram HEVC FHD/30/8 Mbps; o R8 também mostra uma configuração posterior 544×960/29 fps. O arquivo da Galeria com QHD não pode ser explicado apenas por esses eventos.
- **Exportação:** o controle histórico de `reference/SamsungCameraEnhancer_Work_Handoff_R1.zip` (`01_EVIDENCIAS.md` e `evidence/video_ffprobe.json`) inclui amostra Snapchat HD FHD, ~29,93 fps, 143 quadros, HEVC BT.709 e ~9,25 Mbps. A Galeria posterior mostra QHD. Como as amostras são de coletas diferentes, a relação entre VDIS30 e a regressão relatada ainda precisa de um controle pareado. A referência a `RECORDING_BITRATE_FOR_1440P` em `sh9.<clinit>` e as chaves DEX `RECORDING_RESOLUTION_OVERRIDE` e `ADAPTIVE_RECORDING_RESOLUTION_DOWNSCALE_STEP` indicam pontos de configuração. Ainda falta ligar essas chaves ao botão HD, às decisões de Handsets e ao muxer do arquivo da Galeria.

`encoder_request` registra dimensões, bitrate, sinalização cromática e idade da confirmação do sensor no momento do configure. `mux_track` registra formatos das trilhas e o agregado `cadence stage=mux` amostra os PTS que chegam ao MediaMuxer Java. A busca DEX encontrou chamadas a `MediaMuxer.addTrack` em seis classes e uma ponte JNI separada em `IMediaProcessorFactory$CppProxy.createMediaMuxer`. O `libclient.so` exporta essa ponte e contém as classes nativas `SnapMp4MediaMuxer` e `Mp4Muxer`. `native_muxer_factory_return` registra o retorno `NewProcessorResult` dessa fábrica JNI se ela passar pela ponte Java com a frontal selecionada. A rota ativa no botão de salvar ainda depende de observação. A validação do arquivo precisa rodar em qualquer caso. O estimador do log conta somente PTS positivos e crescentes dentro de cada janela. O contador de não crescentes inclui apresentações fora de ordem e precisa ser interpretado junto aos timestamps do arquivo.

### Roteiro físico curto

1. Instale o artefato temporário **SnapchatCaptureExperiment** do PR e habilite somente o seu escopo Snapchat. Use **Snapchat original** com HD ligado. Grave um trecho iluminado de 8–10 s com um alvo em movimento contínuo, referência neutra e uma palma visível no início e no fim. Salve pela mesma rota da Galeria em todos os perfis.
2. Force a parada do Snapchat ao trocar de perfil. Repita com **Roteamento VIDEO_RECORD**, **30 FPS + VDIS Samsung** e **60 FPS + VDIS desligado**. No braço VIDEO_RECORD, confira antes de medir se houve `video_record_route_requested` e `video_record_route_configured`. Repita uma foto, uma lente e um trecho com câmera traseira. Se o botão HD estiver disponível nos dois primeiros perfis, faça também uma tomada curta com HD desligado para identificar a transição.
3. Cruze `session_output` com `request_targets` pelo ID da superfície. Cruze `sensor_sample` e `reader_sample` pelo timestamp e `snap_texture_import` pelo reader, imagem e HardwareBuffer. Use a identidade da EGL window e do codec para separar o encoder da tomada dos encoders posteriores. Compare com `mux_track` e com o MP4 exportado. Os logs registram tempos em domínios diferentes: calcule cadência em cada estágio e use as identidades disponíveis para ligar os estágios antes de calcular qualquer deslocamento.

No Termux, substitua o nome do perfil e o caminho do arquivo a cada coleta.

```sh
profile=stock-hd
out="/sdcard/Download/SCE_R3_${profile}"
su -c 'am force-stop com.snapchat.android'
su -c "logcat -b main -v threadtime -T 1 SCESnap:I SCEAudit:I '*:S'" \
  | grep --line-buffered -E 'SCESnap:.*(armed|session_output|request_targets|video_record_route|fps_session|sensor_|reader_|encoder_|cadence|mux_track|native_muxer|sdk_vdis|sdk_video_vdis)|SCEAudit:.*(configured|videoVdis|videoMode|[Mm]argin|[Cc]rop|rangeSensorMode|snap_texture_import|snap_texture_draw)' \
  > "${out}.log"
```

Depois de interromper a coleta, extraia a contagem de quadros decodificados, os timestamps por quadro e a descrição de ambas as trilhas. O comando de hash é opcional e procura igualdade exata entre imagens decodificadas consecutivas. Use o alvo em movimento para avaliar também duplicatas que a codificação com perdas tornou diferentes.

```sh
clip="/sdcard/Download/SCE_R3_stock-hd.mp4"
ffprobe -v error -count_frames -show_streams -show_format -of json "$clip" > "${out}.streams.json"
ffprobe -v error -select_streams v:0 -show_frames \
  -show_entries frame=best_effort_timestamp_time,duration_time -of csv=p=0 "$clip" > "${out}.frames.csv"
ffprobe -v error -show_packets -show_entries packet=stream_index,pts_time,duration_time,size \
  -of csv=p=0 "$clip" > "${out}.packets.csv"
ffmpeg -v error -i "$clip" -map 0:v:0 -an -fps_mode passthrough -f framemd5 "${out}.framemd5"
```

A hipótese de 60 reais requer deltas próximos de 16,7 ms no sensor e no MP4, ~60 imagens distintas/s em movimento e confirmação do sensor antes do encoder. Compare o primeiro e o último PTS das trilhas, verifique as palmas para medir o sincronismo perceptível, e registre resolução, bitrate e primárias/faixa/transferência/matriz. A paridade de cor requer ainda avaliação visual da cena pareada. O perfil combinado depende da confirmação independente de cadência e estabilização efetivas.

## Validação física de 76442b6 e revisão unificada

O usuário testou os três braços experimentais do R3 e relatou exportação FHD com HD ligado, cadência próxima de 30 e estabilização sem melhora perceptível. A fonte é `SCE_Codex_Handoff_R8/SCE_Snap.txt`. Os números abaixo são linhas desse arquivo local. A coleta começa e termina nos braços experimentais, sem tomada Original pareada nem MP4s correspondentes.

| Braço | Parâmetro solicitado | Resultado observado |
| --- | --- | --- |
| Cadência | PRIVATE FHD forçado, sessão fixa [60,60] e depois [60,60] nos repeats | A consulta com as quatro saídas foi rejeitada (574–578). O repeat efetivo tinha só PRIVATE como alvo (587). O HAL recebeu AE 60, mas reportou duração de 33.333.333 ns. Sensor, reader, EGL e codec mediram ~30 FPS (744–747). |
| VIDEO_RECORD | Alterar o PRIVATE original para use case 3 | A configuração FHD ficou fora da topologia QHD do braço (1577). Na configuração QHD completa, o candidato foi rejeitado pela consulta (1827, 2641). A confirmação de use case 3 ficou ausente. O PRIVATE QHD original alimentou um encoder HEVC FHD, 30 FPS e 8 Mbps (1829, 2006). Uma etapa posterior configurou 544×960 a 29 FPS (2543). |
| VDIS30 | Enviar ON pela rota EffectProcessor (3163–3164) | Resultado proprietário `videoMode=10` e `videoVdisMode=1` (3336–3337 e 3380–3381). O sensor reportou crop ativo inteiro (3387) e a importação PRIVATE QHD ocorreu (3413). Ausência de evento de inicialização do processador VDIS de vídeo, margem ou crop proprietário nessa amostra. |

O R3 apresentou cerca de 30,0 FPS nos estágios observados. A limitação do braço de cadência já estava no sensor/ISP antes de ImageReader, HardwareBuffer e EGL/OES. A linha de 544×960 descreve outro encoder. Ela não identifica a qualidade do arquivo salvo. O log não contém `mux_track` nem retorno da fábrica nativa de muxer, por isso a fronteira entre o último estágio observado e a Galeria permanece aberta.

### Alterações efetivas nesta revisão

- A sonda de cadência preserva o tamanho nativo e a escolha VDIS do Snapchat. Foram removidas a redução forçada de QHD para FHD, a alteração do seletor de AE do app e a aplicação tardia de [60,60] após rejeição da sessão. A configuração elegível precisa ter as quatro saídas conhecidas, PRIVATE FHD, nenhum ID físico atribuído às saídas e suporte positivo do Camera2 antes da intervenção; a alteração de repeats fica restrita a requests que só visam o PRIVATE identificado. O log inclui exposição e AE retornado.
- Quando a combinação FHD fixa com a topologia conhecida é rejeitada, a sonda consulta a sessão original com AE original, o PRIVATE isolado com AE original e fixo e as três combinações que omitem uma saída auxiliar por vez. `fps_topology_probe` mostra a resposta de cada consulta. Todas usam as superfícies reais em configurações de consulta. Nenhuma topologia reduzida é enviada ao HAL para captura.
- O controle Original no APK identificado pelo hash observa as mesmas decisões de qualidade que os demais braços. `quality_recording` relata dimensões pedidas, dimensões selecionadas e bitrate antes da configuração do codec. `quality_resolution_override`, `quality_downscale_step` e `quality_bitrate` registram o valor retornado pelos seletores originais.
- Se o Snapchat invocar `SCameraVideoVDISProcessor.initialize` para a frontal, `sdk_video_vdis_initialize` agora identifica o perfil passado por `SVideoConfig`. Na sonda VDIS30, uma consulta após a inicialização frontal do EffectProcessor chama `SCamera.getSupportedVideoProfiles` para `TYPE_VIDEO_VDIS_PROCESSOR` e registra as opções em `sdk_vdis_profiles`. O controle de EffectProcessor permanece disponível como referência experimental. O módulo evita assumir que um ON do EffectProcessor alimenta o processador de vídeo ou seus dados de movimento.
- O APK **SamsungCameraEnhancer** passa a apresentar **Camera Enhancer**, com seleção de perfis por alvo, compatibilidade e comando Termux copiável. O app usa o pacote e as preferências Samsung existentes. Cada método do provedor autentica UID e pacote do alvo antes de ler somente o perfil daquele app. A build temporária e a assinatura usam o workflow de PR existente com artefato único.

### Rastreamento estático da qualidade

JADX ligou `RECORDING_RESOLUTION_OVERRIDE` ao retorno de `jlf.b(boolean)` e `ADAPTIVE_RECORDING_RESOLUTION_DOWNSCALE_STEP` a `jlf.b0(boolean)`. `ew0.a(int)` escolhe a faixa que inclui `RECORDING_BITRATE_FOR_1440P` quando o lado menor fica entre 1080 e 1440, excluindo 1080. `lvo0.z(ddn0, dga, boolean, boolean)` escolhe dimensão e bitrate com a capacidade do encoder e a política adaptativa. `lvo0.c` lê a configuração real do encoder e pode reconfigurar o renderizador via `ed90.n`. `NEW_RECORDING_RESOLUTION` é um rótulo de métrica desse caminho.

O booleano propagado ao contexto dos seletores precisa ser ligado ao estado do botão HD por comparação pareada. O APK contém escolhas remotas por contexto, e a relação entre Handsets, as chaves de qualidade e a exportação testada continua sem confirmação. O JADX também mostra `Prefer1080pVideoResolutionProvider` (`nli0.c`) e `MediaCodecInfoResolutionProvider` (`sr80.c`) como candidatos usados pela seleção em `ew0.e`. A presença desses seletores explica como a entrada QHD pode acabar em FHD, mas o log físico ainda não atribui a escolha da tomada a um seletor específico.

`kvo0.subscribe` monta o `MediaFormat` do gravador com as dimensões escolhidas por `lvo0` e fixa `frame-rate=30` antes de chamar `ed90.l`. O evento `quality_recorder_format` lê exatamente esse formato na entrada do renderizador. A sonda mantém o MediaFormat original, inclusive no hook de MediaCodec. Um override baseado apenas na combinação FHD/HEVC/8 Mbps poderia atingir um encoder da exportação e não atualizaria o formato guardado pelo aplicativo. Alterar largura, altura ou bitrate do encoder sem validar a seleção anterior ainda poderia quebrar o renderizador, impor upscale ou alterar a decisão de exportação.

O conjunto FHD de 60 FPS requer que a consulta retenha o RAW10 ou que o aplicativo suspenda e restaure essa saída por um ciclo de vídeo/foto comprovado. `ed8.run` alcança a reconfiguração do caminho de gravação e `ego0.a` passa as superfícies ao SDK com um callback novo. O ramo gráfico de `fn9.a` escolhe o consumidor da textura, sem estabelecer a propriedade do estado da foto. O callback de falha `kg9.onConfigureFailed` encaminha a falha. A evidência atual não garante restauração da sessão fotográfica nem das lentes após remover um stream. UHD60 permanece um modo confirmado na câmera Samsung nativa e uma capacidade proprietária anunciada. A configuração correspondente ainda precisa ser demonstrada na topologia Snapchat.

Para VDIS, a rota nativa de MediaRecorder e o delegador do SDK são referências com entradas e saídas diferentes. Ghidra encontrou em `JNI_OnLoad` da biblioteca de efeitos da câmera Samsung os registros JNI de SecEffectProcessor, SecMultiProcessor e variantes de efeito, além de um carregamento de `libsecimaging_pdk.camera.samsung.so`. O SemVDISProcessor do framework fica fora desses registros (`ev_7e452e81850238e4ddaf6906034396f99e3f040c8c45a9f547ffb52c570e0e92`). A reutilização exige perfil de vídeo admitido, buffers com formato e uso compatíveis com a importação OES, margem conhecida, crop por frame e vínculo temporal entre movimento e sensor. A alternativa gráfica também exigiria parear amostras de movimento ao timestamp de cada imagem, reservar margem na captura e aplicar a geometria de forma consistente à prévia, lentes e encoder. Nenhum desses pré-requisitos ficou comprovado para o caminho real no log R3. O módulo mantém a cadeia de textura e os parâmetros cromáticos.

### Próximo teste físico

No LSPosed, desative o módulo Snapchat antigo e habilite a central unificada para os alvos desejados. Use o comando também disponível em **Avançado**. Com a captura de log ativa, teste **Original** com HD desligado e ligado, depois **Sonda de cadência**, **Sonda VDIS** e **VIDEO_RECORD**, sempre forçando a parada do Snapchat entre perfis. Salve pela mesma ação da Galeria, anote a tomada e confirme foto, lente e traseira.

```sh
su -c 'logcat -v threadtime -T 1' | grep --line-buffered -Ei 'SCESnap|SCEAudit|CameraService|Camera3-(Device|OutputStream)|UniHAL|ChiX|CamX|VDIS|MediaCodec|CCodec|ACodec|MediaMuxer' > /sdcard/Download/SCE_Camera_Enhancer.log
```

Cruze `quality_recording`, `quality_recorder_format`, `encoder_request`, `encoder_window`, trilhas do muxer e saída de `ffprobe` para localizar a troca de resolução. Registre as cadências e deltas nos estágios e valide a contagem visual de quadros distintos no MP4. Para medir estabilidade, filme um fundo estático texturizado fazendo a mesma trajetória repetível no controle e no braço VDIS, com orientação, campo de visão e duração comparáveis. Compare as medianas e o percentil 90 de translação em pixels e a mediana de rotação com `python3 scripts/compare-snap-motion.py original.mp4 vdis.mp4` em uma máquina com FFmpeg e libvidstab. O script usa uma largura comum e amostra ambos a 30 FPS apenas para a métrica de movimento. A contagem de quadros reais deve usar os arquivos originais, sem reamostragem.

## Rodada após 3430eb8

Foram processadas as 15.963 linhas de `SCE_Camera_Enhancer.log`. A coleta contém VDIS30, cadência e VIDEO_RECORD. As medianas de sensor e reader foram 29,978 FPS em todos os braços. As medianas de EGL e codec ficaram entre 29,978 e 29,989 FPS. A coleta não traz evento do muxer final nem uma tomada Original pareada.

### Preservar QHD nativo

Nas linhas 3181–3183, 8440–8442 e 14211–14213, o pedido QHD chega a `lvo0.z`, a consulta de override retorna vazio e a seleção nativa escolhe FHD/8 Mbps. `zg51.b` consulta o override antes de chamar o provider. `ew0.e` aceita o primeiro resultado da lista de providers. `nli0.c` prefere candidatos com lado menor de até 1080, enquanto `sr80.c` testa candidatos pelas capacidades do codec. `jlf.b0` controla um caminho separado de redução adaptativa por tela e nível do dispositivo. `kvo0.subscribe` usa o tamanho e bitrate já escolhidos e passa o formato de vídeo para o renderizador.

O perfil **Preservar QHD nativo** atua dentro de `lvo0.z`, no resultado de `nli0.c`, exclusivamente se a gravação frontal já recebe frames de uma saída PRIVATE QHD SDR, a resolução pedida por ambas as etapas é QHD e esse provider retornaria FHD. Antes de instalar essa intervenção, o perfil verifica QHD/30 com entrada por superfície no encoder HEVC de hardware `c2.qti.hevc.encoder`, observado na coleta. A execução mantém a consulta de override, os caminhos adaptativos, a escolha nativa de bitrate e as configurações seguintes de renderizador, codec e exportação. Se o aplicativo pedir FHD, houver uma redução anterior ao provider ou outro provider vencer, a escolha fica com o Snapchat. O MP4 final ainda precisa ser medido porque o exportador pode recomprimir independentemente do gravador.

### VIDEO_RECORD e cadência

As linhas 5140–5175 mostram que a interface pública recusa use case 131072 inclusive na consulta com AE original. O CamX emite `Invalid Stream Use Case 131072`, enquanto a configuração real original funciona. A sessão PRIVATE FHD isolada com [60,60] foi aceita na consulta. Isso separa a rejeição da API pública do limite físico, mas não demonstra 60 FPS em uma sessão aberta.

O perfil **VIDEO_RECORD** agora envia uma única vez por processo a topologia QHD frontal conhecida com use case 3 apenas no PRIVATE. Preserva as três saídas auxiliares, suas superfícies e o use case 131072. Consulta original, normalizada e normalizada com VIDEO_RECORD para comparação. A normalização altera apenas cópias descartáveis de diagnóstico. A confirmação exige `video_record_route_configured`, `streamUseCase 3` no CameraService e os eventos UniHAL da mesma configuração. Se a sessão falhar, retorne ao perfil Original e reinicie o Snapchat.

A **Sonda de cadência** testa as combinações normalizadas de diagnóstico. Após admissão da configuração frontal FHD completa, somente esse perfil permite que a próxima alocação do reader de vídeo em `ed8.run` use FHD no lugar do QHD, para levar a sessão testada da prévia à gravação. A escolha só vale durante essa tarefa e não altera os readers auxiliares. Cada nova sessão ainda passa pelo guard de topologia e pela consulta. Se a consulta da topologia completa normalizada com [60,60] aceitar, envia a configuração de sessão com AE fixo e as quatro saídas originais, incluindo os use cases proprietários. As consultas que retiram auxiliares nunca são enviadas para captura. Nas linhas 438, 5289, 6782 e 7353 o CamX informa caminhos de resolução plena com índices 11 e 16. O índice 7 observado no FastAEC pertence à preparação, portanto esse evento por si só não comprova um modo de gravação a 60. A transição vídeo/foto e a restauração da saída RAW ainda exigem comprovação antes de abrir uma topologia reduzida. O UHD60 proprietário do app Samsung permanece referência com topologia distinta.

### VDIS

Nas linhas 2037–2052, `IsSupported3rdPartySdkVdis` aceita os metadados SDK. O UniHAL escolhe `SNAPCHAT_FOR_SAMSUNG` e **SnapChat For Samsung Preview Front**, com `isSamsungVdisEnabled=false`. Em `MakeSessionParameters`, rebaixa explicitamente `vdisMode=2` para 0. O carregamento de `/vendor/lib64/unihal_scenario.so` aparece no log. Os APKs fornecidos contêm wrappers de SDK e a biblioteca de efeitos, mas não o binário do firmware que implementa essa seleção. A tabela `videoAvailableVdisStreamConfigurations` está declarada entre os nomes das tags do dump. A presença e os valores dela na frontal aparecem no próximo diagnóstico se o framework disponibilizar a chave. O código agora registra classe e origem da causa da exceção do SDK, além dos modos públicos. Um caminho VDIS funcional continua dependendo de valores e configuração efetivamente admitidos. Trocar o cenário proprietário poderia alterar também a rota de tom facial do Snapchat.

### Validação curta

Use o comando único da aba **Avançado**. Force a parada do Snapchat entre perfis. Compare Original e QHD com HD ligado na mesma cena, e faça uma tomada com HD desligado para verificar que o perfil respeita o pedido original. Procure `quality_qhd_selected`, `quality_recorder_format` a 2560×1440, o bitrate escolhido e a resolução do MP4 no `ffprobe`. Em seguida teste VIDEO_RECORD isoladamente e confirme o use case em CameraService e UniHAL. Teste a sonda de cadência e a de VDIS em tomadas separadas. Guarde os MP4s pareados, registre uma foto e teste uma lente e a traseira. Verifique quadros distintos no arquivo original e use `scripts/compare-snap-motion.py` para comparar movimento residual.

## Validação de a2848848

A leitura das 32.347 linhas de `SCE_Camera_Enhancer.log` separou Original, QHD nativo, VDIS30, Cadência e VIDEO_RECORD pelos PIDs. As medianas observadas entre sensor, reader, EGL e codec ficaram entre 29,978 e 30,002 FPS.

- **QHD:** perfil ativo na linha 7500. O sensor entregou frames à saída PRIVATE QHD antes de o gravador receber e reduzir o pedido QHD a FHD/8 Mbps (11237–11239). O hook anterior em `nli0.c` não registrou substituição. O log não identifica se o outro provedor venceu ou se o hook ficou fora do caminho executado. Agora a intervenção ocorre em `ew0.e`, após a escolha do provedor e antes da política de bitrate do gravador. Admite apenas pedido QHD com fonte QHD ativa, codec compatível, resultado FHD de um dos dois provedores auditados e passagem por `jlf.b` com override vazio durante essa chamada. Preserva o identificador do provedor no retorno. `quality_qhd_ready`, `quality_qhd_candidate` e `quality_qhd_selected` discriminam a instalação, a candidatura e a troca. O encoder e o MP4 precisam ser medidos separadamente.
- **Cadência:** a sessão AE60 entrou tanto na prévia quanto na gravação (20025–20261 e 22727–22957). O log voltou [60,60] com exposição 16.622.331 ns, quadro 33.333.333 ns e modo 11 em 4000×3000 (trecho 22957–24341). A evidência aponta para a configuração física ou o processamento da topologia em sessão. O teste a60 em PRIVATE isolado segue sendo uma consulta, e a restauração de foto após retirar as auxiliares ainda não foi validada. A taxa de 30 FPS do gravador fica intacta até haver cadência real na entrada.
- **VIDEO_RECORD:** CameraService e UniHAL confirmaram a configuração QHD real com `scenarioType(RECORD)` e `stream_use_case(3)` (29259–29554). A importação OES continuou recebendo buffers QHD. A seleção do gravador ainda foi FHD nas linhas 30380–30382. Esse perfil permanece separado.
- **VDIS:** a consulta SDK lança `IllegalArgumentException` em `yma.i` (13466). No braço VDIS, o UniHAL manteve o veto de 2 para 0 (16316). No braço VIDEO_RECORD, o UniHAL registrou que o HAL suporta VDIS para aquela configuração e ainda recebeu `unihalVideoMode=0`. Isso justifica investigar a rota RECORD, sem estabelecer que o modo SDK será admitido nela. Para decompilar a decisão nativa são necessários `/vendor/lib64/unihal_scenario.so`, os ELFs de UniHAL e do HAL de câmera identificados nas linhas de caminho de `/proc/<PID-do-provider>/maps`, os arquivos de configuração de câmera correspondentes em `/vendor/etc/camera` ou `/odm/etc/camera` e o JAR de framework que define `com.samsung.android.sep.camera.video.SemVDISProcessor`. Preserve o firmware exato e compartilhe esses artefatos fora do Git.

Nesta revisão, valide apenas **Original** e **Preservar QHD nativo** com HD ligado, usando o comando de **Avançado** acima. Force a parada do Snapchat ao mudar de perfil. Salve pela mesma ação da Galeria e compare a sequência `quality_qhd_candidate` → `quality_qhd_selected` → `quality_recorder_format` com a dimensão medida no MP4.

## Validação de 79698885 e nova rodada

Nas 23.117 linhas, as medianas do sensor ficaram entre 29,978 e 30,002 FPS. O braço QHD abriu a sessão PRIVATE QHD (20213) e entregou um HardwareBuffer QHD ao OES (21401). O primeiro encoder recebeu FHD30 a 8 Mbps (21404). Entre a amostra de sensor QHD (21400) e a seleção passaram 247 ms. O log prova que o hook de `ew0.e` foi instalado (18146), mas a falta de evento de entrada ou candidato impede distinguir inlining, escopo, argumentos ou um retorno fora da lista de providers. A consulta `jlf.b` foi observada na própria tomada (21402).

- **Preservar QHD nativo:** o perfil passa a preencher o override vazio de `jlf.b` com o próprio objeto QHD pedido por `lvo0.z`, uma vez dentro da recomputação daquele pedido. `zg51.b` consome o override antes de chamar o provider. Exige QHD real na fonte frontal SDR, pedido QHD e codec de hardware compatível. Configuração explícita tem precedência. Cruze `quality_qhd_scope`, `quality_qhd_override`, `quality_recording` e `quality_recorder_format`. O bitrate, o renderizador e a exportação continuam a cargo do aplicativo.
- **VIDEO_RECORD + VDIS:** combina o roteamento QHD com a solicitação Samsung na chamada original `y5k0.A`. A superfície PRIVATE QHD já existia antes da solicitação anterior (15084–15103). O perfil exige alocação QHD recente ou o dispositivo associado à sessão RECORD. A mensagem genérica de suporte VDIS aparece também antes do veto 2 → 0 em PREVIEW (15159–15178). Compare `sdk_vdis`, `stream_use_case(3)`, `MakeSessionParameters` e `sdk_vdis_result` para medir modo efetivo, margem, crop e processamento.
- **VIDEO_RECORD + cadência FHD:** o novo braço combina use case 3 e AE60 na sessão FHD do reader de gravação, identificada pela transição `ed8.run`. A prévia mantém o comportamento da sonda AE60 original. O braço solicita min/max proprietários de 60 somente se ambos forem anunciados como chaves de sessão e aparecerem na cópia de request. Conserva as saídas fotográficas. Uma sessão PRIVATE isolada ainda depende de comprovar como o SDK suspende e restaura as auxiliares. A taxa do encoder continua original.

Use a coleta de **Avançado**. Force a parada do Snapchat entre perfis. No QHD, grave com HD ligado e compare `quality_qhd_override applied=true`, `quality_recording selected=2560x1440`, o formato de encoder e a dimensão no MP4 da Galeria. Nos perfis combinados, confira o use case 3 no HAL, compare movimento pareado no VDIS e meça duração e timestamps de sensor no braço FHD. Faça uma foto depois de gravar em cada perfil combinado.

### Artefatos de firmware para UniHAL

Com a frontal aberta no Snapchat, execute no Termux. O comando coleta os ELFs selecionados dos processos do provider, o cenário UniHAL, JARs e configurações de câmera em um arquivo local.

```sh
su -c '
work=$(mktemp -d /data/local/tmp/sce-firmware.XXXXXX) || exit 1
{
  [ ! -f /vendor/lib64/unihal_scenario.so ] || printf "%s\n" /vendor/lib64/unihal_scenario.so
  for pid in $(ps -A -o PID,NAME | awk "/camera[.]provider|camera-provider/ {print \$1}"); do
    awk "\$NF ~ /^\\/(vendor|odm)\\// && \$NF ~ /(unihal|camera|camx|vdis|chi[^/]*[.]so)/ {print \$NF}" /proc/"$pid"/maps
  done
  find /vendor/etc/camera /odm/etc/camera -type f 2>/dev/null
  find /system/framework /system_ext/framework /vendor/framework -maxdepth 2 -type f -iname "*cam*.jar" 2>/dev/null
} | sed "s|^/||" | sort -u > "$work/files"
getprop ro.build.fingerprint > "$work/fingerprint"
printf "%s\n" "${work#/}/fingerprint" >> "$work/files"
tar -czf /sdcard/Download/SCE_UniHAL_firmware.tar.gz -C / -T "$work/files"
'
```
