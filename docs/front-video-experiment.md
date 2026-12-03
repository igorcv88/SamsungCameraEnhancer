# Perfil ISP no vídeo frontal SDR do S25 Ultra DZIF

## Resultado físico da rodada de iluminação

No `SCE_R1.txt`, a gravação Samsung UHD60 usou HEVC, 3840×2160 e bitrate configurado de 120 Mbps. A sequência 8 contém pares request/result Core2 nos frames 340 e 459. Nos dois, o HAL retornou `lightConditionEnableMode=1`, `cameraClient=0`, `shootingMode=3`, nível preto dinâmico 256,75 e duração de frame de 16,666666 ms. A margem VDIS foi 20 e o modo proprietário de estabilização retornou 103. `liveHdrState=0` aparece nos frames 340 e 400. O campo está ausente no 459. O usuário não viu diferença cromática. A edição isolada da iluminação fica encerrada para as condições testadas e foi retirada do módulo.

Na mesma coleta, a prévia Samsung em modo Vídeo já usava cliente 0 e modo 3, com intent 1 e faixa [15,60]. A gravação usava intent 3. No Snapchat, o resultado manteve cliente 4, modo 1 e nível preto 64. O HDR interno variou entre 0 e 1 mesmo com esse perfil. Na auditoria anterior, Snapchat e WhatsApp tiveram curvas privadas próximas entre si e diferentes da Samsung. A curva pública coincidia nos 20 pares. O contraste demonstra divergência anterior à codificação, mas a participação exata do ISP, do processamento posterior e da cena na aparência final continua aberta.

## Pontos de intervenção verificados no DEX

- `x8.j.accept` escreve o ID do enum em `SemCaptureRequest.l` ao popular parâmetros do maker. O enum Samsung atribui 0 a `SAMSUNG_DEFAULT` e 4 a `SAMSUNG_VIP_SDK`. Essa mudança experimental usa o valor da tag dentro de um request do app Samsung. A identidade do processo e as permissões do serviço seguem as originais.
- `MakerBase.createRequestBuilder` escreve o modo do maker em `SemCaptureRequest.j0`. `MakerBase.buildCameraParameter` escreve o mesmo modo como `shootingmode` em `SemCameraParameter`. Em `CamDeviceImpl.X`, o Core2 aplica esse parâmetro via `u0`, monta `SessionConfiguration` e usa `d0.accept` para construir os parâmetros de sessão a partir do builder lógico de prévia. As tags privadas de cliente (0x8129005f) e modo (0x8129000d) aparecem na lista Samsung de chaves de sessão da frontal. A lista pública genérica dessa coleta contém só a faixa de FPS. A aceitação final das tags na configuração depende do serviço e do HAL.
- `CamDeviceImpl.y0` e `z0` usam `setRepeatingBurst` com callbacks distintos de prévia e gravação. O módulo carrega o perfil nos parâmetros Camera2 da sessão e nos lotes com esses callbacks, mantendo os intents e todas as superfícies originais. Um marcador de geração acompanha o callback de configuração até a sessão e exclui instâncias antigas. O módulo copia o request com o construtor usado pelo próprio builder e altera só os campos selecionados na cópia. Se um lote contiver request incompatível ou a cópia falhar, o lote stock segue inteiro.
- Nos braços com modo 1, a alteração cobre o parâmetro privado de sessão `shootingmode` e a tag Camera2. A escrita privada é adiada até a cópia do request real da sessão estar pronta, ainda sob a trava do Core2. Quando a sessão precisa seguir pelo caminho original, o módulo tenta aplicar os parâmetros stock. Uma falha de configuração ou submissão do HAL ainda pode exigir trocar para Original Samsung e reiniciar o processo. Não há retry automático de uma gravação ativa.
- O ponto é restrito ao processo da Câmera Samsung, frontal lógica 1, sessão padrão de Vídeo SDR e APK/firmware auditados. O módulo começa em Original Samsung, inclusive para quem atualiza a partir da opção de iluminação antiga. Não há alterações em mídia, metadados exclusivos de resultado, encoder, FPS, configurações VDIS, superfícies ou HAL. Uma mudança de perfil ainda pode alterar a estabilização efetiva ou a cadência interna. Essas são medidas de regressão obrigatórias.

| Perfil | Cliente Camera2 | Modo Camera2 / privado |
| --- | ---: | ---: |
| Original Samsung | 0 | 3 |
| A · Cliente ISP 4 | 4 | 3 |
| B · Modo ISP 1 | 0 | 1 |
| A + B · Cliente 4 e modo 1 | 4 | 1 |

Primeiro compare A com Original. Depois, B mede o efeito do modo com cliente stock, e A + B permite comparar o efeito combinado contra os dois braços isolados. A iluminação permanece no valor criado pelo app em todos os braços. `session_requested` mostra o que o módulo enviou e `session_configured` mostra que o framework configurou a sessão. Os pares `CORE2_PREVIEW_*` e `CORE2_RECORD_*` informam os valores de request e de resultado. Compare-os por processo, frame e sequência. `burst_submitted` registra fase e sequência. Uma mensagem de lote descartado ou ignorado indica uma fase parcialmente tratada. Exclua esse clipe da comparação causal. Se os parâmetros enviados não aparecem no resultado ou se a cromática e os demais sinais divergirem, preserve essa distinção no relato.

## Validação física curta

1. No LSPosed, ative o módulo para a Câmera Samsung. Selecione **Original Samsung**, force a parada da câmera e abra diretamente o modo Vídeo frontal UHD60 SDR HEVC. Aguarde cinco segundos de prévia e grave 15 segundos. Selecione **A · Cliente ISP 4**, force a parada e repita na mesma luz, com o mesmo enquadramento e um objeto neutro. Observe a prévia antes de gravar, durante a gravação e no arquivo. Use Snapchat sem lente como referência cromática. O mesmo clip pode incluir uma panorâmica e alguns passos para testar VDIS.
2. Teste **B** isoladamente mesmo se A não mudar a cor. Teste **A + B** se os dois braços isolados não trouxerem regressão de captura. Pare cada perfil se a sessão falhar, a cor piorar ou o vídeo perder fluidez. Compare com o original 3840×2160, HEVC, bitrate em cena pareada, áudio, cadência próxima de 16,67 ms com frames distintos em movimento, tremor, nitidez e recorte. Confira logs de preview/record, tempos do sensor, margem VDIS e curvas privadas. Resultado ausente em um frame não equivale a zero.
3. Com A ligado, abra traseira, foto e HDR para confirmar o caminho original. Se houver falha, selecione **Original Samsung** ou desative o módulo no LSPosed e force a parada da câmera. Em Termux com root, rode `bash collect-camera-audit.sh front-video client` para o primeiro A/B. Use `mode` ou `both` nas rodadas correspondentes. O ZIP contém logs locais, sem clipes.

A alternativa Snapchat 60 FPS com VDIS continua dependente de um perfil frontal suportado e de medição de cadência real. O experimento atual deixa o Snapchat como referência.
