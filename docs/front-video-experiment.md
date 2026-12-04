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

## R3 e prioridade da versão 0.4.0

A análise leu os 74 blocos completos de metadados e os cinco arquivos comparativos. Os vídeos correspondem ao teste visual anterior aos trechos registrados em R3. Não há sessão A+B em R3. A correspondência dos vídeos MODO1/2/3 com A/B/A+B vem da seleção relatada no teste físico.

| Vídeo | HEVC SDR | FPS médios no stream | Intervalo mediano entre PTS | Bitrate de vídeo |
| --- | --- | ---: | ---: | ---: |
| Original | 3840×2160 | 59,35 | 16,67 ms | 115,35 Mbps |
| MODO1 | 3840×2160 | 29,98 | 33,36 ms | 109,93 Mbps |
| MODO2 | 3840×2160 | 29,98 | 33,36 ms | 110,96 Mbps |
| MODO3 | 3840×2160 | 29,98 | 33,36 ms | 107,83 Mbps |
| Snapchat | 1920×1080 | 30,00 | 33,33 ms | 8,77 Mbps |

Todos declaram HEVC Main, 8-bit 4:2:0 e BT.709 de faixa limitada. A cadência de MODO2 no arquivo é 29,98 fps, embora a Galeria exiba 29. Amostras de quadro e a captura corrigida são consistentes com B mais acinzentado e A+B mais próximo do Snapchat. A reprodução de pele, a separação dos lábios e os meios-tons continuam diferentes. Enquadramento, pose e exposição variam entre os clipes, então a comparação é visual e qualitativa.

| R3 | Cliente / modo no HAL | Duração do frame | Exposição | Preto dinâmico | VDIS / estabilização |
| --- | --- | ---: | ---: | ---: | --- |
| A, geração 2, sequência 3 | 4 / 3 | 33,359906 ms | 33,244662 ms | 64 | margem 20, operação 103 |
| A, geração 3, sequência 1 | 4 / 3 | 33,396385 ms | 33,244662 ms | 256,25 | margem 20, operação 103 |
| B, geração 2, sequência 3 | 0 / 1 | 33,359906 ms | 33,244662 ms | 64 | margem ausente, operação 0 |

As dez amostras de gravação mantêm AE automático, faixa [15,60], exposição de 33,244662 ms e cadência de sensor próxima de 30. O limite de exposição de um frame a 60 fps seria cerca de 16,67 ms. O gravador continuou configurado para 60 fps, HEVC e 120 Mbps. Portanto a redução já ocorria na captura. A faixa variável deixa o AE usar uma exposição longa, mas um modo de leitura limitado a 30 poderia produzir exatamente o mesmo conjunto de medições. A troca de preto já aparece no primeiro frame de prévia coletado na segunda sessão A, após reabrir a câmera. Modo nominal, estabilização, cadência e nível branco 1023 coexistem com os dois níveis pretos. Isso faz do preto um sinal dependente da sessão e insuficiente para identificar sozinho um modo de leitura ou a cromática.

### Cadência e configuração

O DEX mostra `x8.r.l` obtendo uma faixa de `a9.k.j` e passando os limites para `x8.k.e`. Esse setter escreve `recordingMinFps` e `recordingMaxFps` nas chaves Core2 `c0` e `b0`. O máximo também alimenta `recording-fps` em `MakerBase.buildCameraParameter`. A frontal anuncia [60,60], e as duas chaves privadas aparecem na lista Samsung de parâmetros de sessão. O mapa público anuncia duração mínima de ~33,33 ms em UHD, apesar dos 60 reais no caminho stock Samsung. O módulo conserva o grafo SDR nativo e só habilita os braços novos se a própria configuração privada da Samsung já solicitar 60. UHD60 é o alvo de validação. A guarda também admite outros modos frontais SDR nativos de 60 fps.

| Perfil novo | Parâmetro Camera2 inicial | Lotes de prévia e gravação |
| --- | --- | --- |
| A · AE fixo em 60 FPS | cliente 4, AE [60,60] | cliente 4, AE [60,60] |
| A · Cliente 4 após configurar a sessão | sessão inteiramente stock | cliente 4, AE stock |
| A · AE e mínimo Samsung em 60 FPS | cliente 4, AE [60,60], mínimo privado 60 | cliente 4, AE [60,60], mínimo privado 60 |

Os três braços mantêm modo 3. O braço com mínimo Samsung exige uma faixa privada original [15,60] ou [60,60] no request efetivo. Preserva o máximo e a string privada `recording-fps`. Os braços fixos verificam a faixa anunciada no dispositivo e mantêm AE/AWB automáticos. O ajuste usa a cópia dos requests stock e não escreve ISO, exposição, duração de frame, cor ou opções VDIS. Cliente 4 somente nos lotes testa se a seleção cromática pode ser posterior. Como cliente é chave de sessão Samsung, o HAL ainda pode mudar o modo de leitura por causa do primeiro lote, manter o cliente latched em 0 ou reescrever a solicitação.

O DEX declara `rangeSensorMode` e `cameraClientHint` sem guardar as chaves de request em campos usados nesse fluxo. `adaptivePixelMode` e `streamType` têm declarações e usos, mas a inspeção não identificou valores que selecionem comprovadamente o modo de leitura UHD60 frontal com cliente 4. O diagnóstico passa a observar os índices de sensor, modo de pixel, binning, alvo/limites privados de FPS e troca dinâmica se forem publicados pelo HAL. As chaves de leitura pura são observadas como evidência. Elas não são gravadas.

### Cromática adicional e teste físico

A curva tonal pública nos dez resultados do R3 é idêntica. Algumas matrizes AWB coincidem entre A e B mesmo com níveis pretos diferentes. A curva privada varia dentro da mesma sessão e aparece em cinco dos dez resultados. `colorSpaceMode=0`, `liveHdrMode=2` e `liveHdrLevel=0` também coincidem em A e B. Isso deixa as diferenças de processamento privado como hipótese para os meios-tons e a cromática residual. Falta uma captura pareada A/A+B na mesma cena com matriz, curva privada e sinal de leitura para isolar o componente adicional sem mudar o modo 3.

1. Faça Original, A antigo e **A · AE fixo em 60 FPS** na mesma luz forte. Repita Original e A fixo em luz mais baixa, sem mover o enquadramento. O teste deve manter UHD60 SDR HEVC e incluir rosto, objeto neutro e movimento. Use `bash collect-camera-audit.sh front-video client_fixed` para a dupla Original e A fixo. Forçar a parada entre perfis mantém a condição de partida comparável.
2. Se A fixo continuar a ~33 ms, teste **A · AE e mínimo Samsung em 60 FPS** (`client_sync`) para separar a faixa pública do mínimo proprietário. Teste também **A · Cliente 4 após configurar a sessão** (`client_repeat`) para separar o parâmetro inicial dos lotes. Confirme o cliente na sessão e nos lotes pelo log, depois confira os resultados Core2.
3. Só considere UHD60 recuperado quando o sensor e o arquivo tiverem cadência próxima de 16,67 ms com frames distintos em movimento, HEVC e bitrate correspondente ao original. Compare margem VDIS/operação e tremor/recorte visual. Se [60,60] aparece no resultado mas a captura fica a 33 ms mesmo em luz forte, isso enfraquece a hipótese de AE livre e aponta para restrição interna ao caminho de captura, sem identificar por si o nó limitante. Se cair a 16,67 ms mas escurecer, registre o compromisso de exposição. Se recuperar a cadência, compare pele, lábios e meios-tons na prévia e nos clipes com um Snapchat e A+B pareados. Desative o perfil e force a parada para reverter.

## R4 — correção da admissão por fase (0.5.0)

O teste físico de 0.4.0 não validou os braços de cadência fixa. R4 linhas 1604 e 3978: ambos rejeitados com skipped_session_request_signature, AE [15,30], mínimo 15 e máximo 60. Os 60 fps observados eram stock, cliente 0. CLIENT_REPEAT foi o preferido visualmente, mas conservou aproximadamente 29,98 fps e exposição de 33,244662 ms. R4 linhas 2816–2820 confirmam sessão cliente 0 e lotes cliente 4. Linhas 2878–2921 confirmam request de gravação cliente 4, modo 3, AE [15,60] e faixa privada 15–60. A equivalência Snapchat ainda não foi alcançada.

A admissão agora aceita [15,30] exclusivamente no template de sessão nativa SDR60, com faixa privada de gravação 15–60 ou 60–60, demais proteções originais e AE automático. Os lotes posteriores continuam limitados a [15,60] ou [60,60]. CLIENT_FIXED e CLIENT_SYNC alteram a sessão e os lotes; CLIENT_REPEAT_FIXED e CLIENT_REPEAT_SYNC preservam integralmente o template da sessão e aplicam os controles somente aos lotes. Nenhum perfil modifica ISO, exposição manual, encoder, estabilização ou superfícies. O CLIENT_REPEAT anterior fica intacto como referência. A preferência antiga permanece selecionável.

| Perfil | Cliente / AE na sessão | Cliente / AE nos lotes | Mínimo proprietário |
|---|---|---|---|
| client_fixed | 4 / 60–60 | 4 / 60–60 | stock |
| client_sync | 4 / 60–60 | 4 / 60–60 | 60 na sessão e lotes |
| client_repeat | stock | 4 / stock | stock |
| client_repeat_fixed | stock | 4 / 60–60 | stock |
| client_repeat_sync | stock | 4 / 60–60 | 60 somente nos lotes |

Teste em primeiro lugar os dois novos perfis tardios, depois os dois corrigidos, em UHD60 SDR e mesma luz. Force-stop a câmera a cada troca. Use coleta contínua SCEAudit (não dump retrospectivo). Capture 8–10 s por perfil e alguns segundos de movimento com o aparelho em segurança. O resultado de cada perfil só conta se session_configured e burst_submitted mostrarem a intervenção pretendida e CORE2_RECORD_REQUEST/RESULT confirmarem cliente 4, faixa AE, mínimo proprietário e cadência real. Verifique timestamps, ausência de duplicação de frames, HEVC, VDIS e cor. Ausência de tag não é zero. Se o HAL continuar em 30 fps apesar das solicitações confirmadas, investigar o modo de leitura do sensor e o AE; não forçar o encoder nem afirmar que a correção foi física. A análise cromática adicional depende desses testes e de cenas comparáveis; não há LUT nesta revisão.

## R5/R6 — cromática após recuperação da cadência (R7)

R5 confirmou cliente 4 e cadência próxima de 60 fps nos quatro braços fixos. CLIENT_REPEAT_FIXED preserva a sessão original, modo 3, AE [60,60] nos lotes e mínimo proprietário stock. Foi escolhido como controle experimental, não como solução cromática final. R6 confirmou transporte privado de preferências, perfil armado, gravação cliente 4/AE [60,60] e arquivo reportado a 60 fps. A comparação visual continua distante do Snapchat; não houve alteração de cor no PR #3.

R5 linhas 5390–5450 e 2284–2345 (resultados representativos, cenas não idênticas): Tardio 1 / Snapchat, exposição 16,622331 / 33,244662 ms, ISO 97 / 89, ganhos vermelho 2,12793 / 2,140625 e azul 1,68652 / 1,66016. A razão exposição×ISO corresponde a aproximadamente 0,88 EV sob resposta comparável do sensor; não prova diferença de alvo AE ou metering facial. Ambos retornam liveHdrMode=2 e liveHdrLevel=0, mas liveHdrState=0/1. LightCondition=0/1, NR=FAST/HQ, edge=FAST/HQ. Os requests Snapchat correspondentes (2346 em diante) confirmam LightCondition=1, NR e edge=2, compensação 0; liveHdrState é resultado e não deve ser forçado. O DEX auditado e a implementação R1 (afbf915d...) verificam SemCaptureRequest.M para lightConditionEnableMode, já aceito pelo HAL quando cliente 0; o efeito combinado com cliente 4 permanece desconhecido. Não há controle de HDR interno identificado com valor diferente do Tardio 1 neste par. A investigação deve medir se LightCondition combinado muda esse estado; não confundir com gravação HDR HLG.

Três braços opt-in, separados, todos derivados de CLIENT_REPEAT_FIXED. Sessão inicial, cliente 4 tardio, modo 3, AE [60,60], VDIS e superfícies conservados. Cor 1 altera só LightCondition para 1; Cor 2 testa alvo AE +0,75 EV aproximado (quantizado à faixa e passo anunciados, 0,5–1 EV; sem bloquear AE/AWB, sem ISO manual, apenas compensação stock 0 e AE destravado); Cor 3 altera NR e edge juntos para HQ se ambos anunciados e originais FAST. Cor 3 testa tratamento de detalhe/ruído, não uma intervenção cromática comprovada; se houver melhora, separar NR de edge depois. O controle Tardio 1 não muda. Não há saturação artificial, LUT, matriz copiada nem alteração no encoder, resolução, traseira, foto ou HDR. A falha de validação descarta todo o lote copiado e mantém stock; deve ser detectada e excluída da comparação. Nenhum resultado físico presumido.

R7: grave Tardio 1, Cor 1, Cor 2, Cor 3 e Snapchat sem lente, 8–10 s cada, frontal, luz/enquadramento iguais, rosto e referência neutra; não toque no ajuste de exposição. Force-stop Samsung a cada troca. Coleta contínua `su -c "logcat -b main -v threadtime -T 1 SCEAudit:I '*:S'" > /sdcard/Download/SCE_R7.txt`. Compare aparência e FPS do arquivo, movimento/VDIS, pares CORE2_RECORD_REQUEST/RESULT, duração do sensor, cliente, exposição e ISO, AE compensation, NR/edge, LightCondition e HDR interno. O HDR interno permanece hipótese, não conclusão causal; se cor 1 não o alterar, a próxima investigação deve localizar seleção de modo/stream no HAL/SDK ou processamento posterior, não atribuir o estado ao nível HDR por tentativa e erro. Não combinar braços antes de medir os efeitos isolados.

## R7 conclusion / R8 observation-only round

R7: all 3 color arms submitted as intended, client 4, mode 3, AE [60,60]. 11 unique Core2 recording samples, 2 control, 3 each color arm (log includes duplicate copy). Frame duration 16.735756 ms. LightCondition=1 returned on Cor 1, detected condition remained 0, no material visual change; absent HDR state in these samples is not OFF. Cor 2 applied 8 AE steps, ISO median 95 vs 62 control, same exposure 16.622331 ms. User rejected excess highlights; no exposure tuning proposed. Cor 3 returned HQ NR/edge, no material visual improvement. Snapchat settled samples (frames 59/119/180) used exposure 33.244662 ms, ISO 33/33/27, liveHdrState=0, mode 1, intent 1. Public curve identical in the selected results; private globalToneMap numeric-array RMSE vs median Snapchat ~0.00585 control (one complete curve) and ~0.01186 representative Cor 2. This is not a calibrated perceptual metric; semantics of the 514 entries are not established. HDR SDK VIDEO_HDR_OFF is observed on Snapchat. Similar AWB and curve yet visibly different color motivates topology and SW-ISP observation, not additional parameter writes.

R8 adds only observation in Samsung Camera and Snapchat. Select Tardio 1 (do not select Cor 1/2/3); existing experiments and camera scope are unchanged. The PIPELINE tag suffix logs bounded output Surface identities, dimensions/format/dataspace when exposed, output dynamic range/use case, session parameter summary, ImageReader/SurfaceTexture/MediaRecorder/MediaCodec surface routing, encoder color metadata if supplied, SDK effect processor lifecycle and surface arguments if methods exist. Shader source is never logged; Java GLES20 source submission yields SHA-256 and coarse token flags only, plus attach/link calls. Token matches or link calls do not prove execution or color transformation. Java Surface identities and GL handles are process/context-local; matching identity supports association but different wrappers may share native resources. Native SDK/GL calls may bypass hooks completely. No frame pixels, raw shader source, uniforms, face data, file paths, account data, or arbitrary object strings. No per-frame readback or rendering hooks. SW-ISP rational arrays can now be serialized under the existing exact metadata allowlist. Unavailable metadata is not zero. No changes to FrontVideoExperiment, policy, profile transport, encoder or preferences. Existing audit logging may affect timing; new observations are bounded by operation type.

R8 physical: start continuous log, force-stop Samsung and Snapchat before each app is opened (fresh shader construction), select Tardio 1, record 8–10 s with fixed scene and neutral reference; repeat Snapchat without lenses. Keep both original MP4 files if possible for later calibrated decode/PTS comparison; no need to repeat the rejected color arms. End collection. Compare session graph, encoder inputs, SDK calls, shader fingerprints, public/privately reported color parameters and cadence. If Java hooks cannot identify native rendering stages, use exact installed APK/SDK library reverse engineering in Work before implementing further color changes.
