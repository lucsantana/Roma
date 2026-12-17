# Nome do app: ROMA, nunca BitChat

O Roma é montado a partir do código fixado do Bitchat (iOS/macOS e Android) mais a camada do Roma. O nome original aparecia ao usuário porque o script de montagem trocava só o nome exibido do ícone. Este documento cataloga todas as menções, diz o que foi trocado e o que fica, e por quê.

A regra fica em `scripts/prepare.py` (`rebrand_text`, `rebrand_android`, `rebrand_ios`) e o teste `tests/test_rebrand.py` falha se o nome voltar a aparecer em qualquer texto visível.

## Tamanho da varredura

| Origem | Arquivos com "bitchat" | Ocorrências |
| --- | --- | --- |
| Código Bitchat iOS/macOS fixado | 517 | 3.504 |
| Código Bitchat Android fixado | 571 | 5.299 |
| Repositório Roma (camada, scripts, testes, docs) | 45 | 331 |

A grande maioria são nomes internos de código (pacote `com.bitchat.android`, módulo Swift `bitchat`, tipos como `BitchatMessage`, pastas `bitchat/`). Ninguém vê esses nomes no app.

## Trocado para ROMA (visível ao usuário)

| Onde | O que aparecia | Agora |
| --- | --- | --- |
| macOS: nome do `.app` dentro do zip do CI | `bitchat.app` | `ROMA.app` |
| macOS: menu do app (Sobre / Ocultar / Encerrar) e `CFBundleName` | bitchat | ROMA |
| iOS: nome do produto (`PRODUCT_NAME`, 4 configurações) | bitchat | ROMA (módulo Swift continua `bitchat` para o código compilar igual) |
| iOS/macOS: textos traduzidos (`Localizable.xcstrings`, 12 chaves × 30 idiomas, 356 textos) | "restart bitchat…", "open bitchat to read", "bitchatters nearby!", nome do app em Info | ROMA |
| iOS: extensão de compartilhamento (2 chaves × 30 idiomas) | "Saved in bitchat" | ROMA |
| iOS: logo do cabeçalho da tela de canais | `bitchat/` | `ROMA/` |
| iOS: textos de permissão (Bluetooth, localização) | "other bitchat users", "bitchat messages" | ROMA |
| iOS: convite de canal | link da App Store do Bitchat | link do Roma no GitHub |
| Android: `strings.xml` (39 textos em inglês, traduzidos em 35 pastas de idioma) | permissões, bateria, notificações, "Quit bitchat", compartilhar/instalar APK | ROMA |
| Android: textos fixos no código (onboarding, permissões, Bluetooth, hotspot, verificação do APK) | "bitchat needs…", "Share BitChat" | ROMA |
| Android: página de download pelo hotspot e nome do arquivo | "Download BitChat", `bitchat-x.apk` | "Download ROMA", `roma-x.apk` |
| Android: título da tela de compartilhar o app (manifesto) | Share BitChat | Share ROMA |
| Telas do Roma (iOS e Android) | "Bitchat" no topo da área Bluetooth, "Bluetooth · Bitchat", "disponíveis no Bitchat", "Abra o ROMA ou Bitchat" | "Bluetooth", "Malha Bluetooth", "disponíveis via Bluetooth", "Abra o ROMA" |
| iOS/macOS: links que o próprio Roma cria (menções e canais no chat, toque em notificação, retorno da extensão de compartilhar) | `bitchat://…`, que o sistema podia entregar ao Bitchat original | `roma://…`; o app registra `roma` e continua aceitando `bitchat` |
| Aviso Meshtastic (iOS e Android) | "ponte automática com o Bitchat" | "ponte automática com as conversas Bluetooth" |

## Mantido de propósito (compatibilidade ou uso interno)

| O quê | Por que fica |
| --- | --- |
| Links `bitchat://` recebidos de fora (verificação por QR, convites de canal `bitchat://geohash/…`) e o esquema `bitchat` registrado junto com `roma` | É o formato que os aparelhos Bitchat geram e leem. Trocar quebra a verificação e os convites com quem usa Bitchat. |
| Contextos de assinatura e criptografia (`bitchat-vouch-v1`, `bitchat-verify-v1`, `bitchat-group-v1`, `bitchat-prekey-v1`, …) | Fazem parte do protocolo. Trocar impede a conversa com qualquer outro aparelho. |
| Prefixo `bitchat1:` nas mensagens via Nostr e UUID do serviço Bluetooth | Protocolo de rede. |
| Chaves de armazenamento e Keychain (`bitchat.nickname`, `bitchat.keychain`, …) | Trocar apagaria identidade, apelido e conversas já salvas. |
| Pacote `com.bitchat.android`, módulo `bitchat`, tipos `Bitchat*`, pastas `bitchat/` | Código interno; ninguém vê. Renomear 1.000+ arquivos dificultaria atualizar a base. |
| Nomes dos esquemas do Xcode (`bitchat (iOS)`, `bitchat (macOS)`) | Só aparecem para quem compila no Xcode. |
| IDs de canais de notificação do Android (`bitchat_dm_notifications`, …) | Internos; o nome que aparece em Ajustes do Android vem dos textos, que já dizem ROMA. |
| Telas de depuração e app de relógio (Wear) | Não fazem parte do app entregue. |
| `upstream.lock.json`, `THIRD_PARTY.md`, README e docs técnicos | Atribuição exigida pela licença e descrição correta da compatibilidade com a rede Bitchat. |
| Endereços do repositório original (lista de relays) | Fonte de dados pública; não aparece como nome do app. |

## Como o nome não volta

- `rebrand_text` troca o nome só em texto corrido. Ele não toca links `bitchat://`, domínios, nomes com ponto ou sublinhado nem identificadores de protocolo.
- Os arquivos de código são tratados por lista fechada, e só dentro de textos entre aspas. Se o Bitchat mudar um desses arquivos, a montagem falha em vez de deixar o nome passar.
- `tests/test_rebrand.py` confere, no app montado, todos os textos traduzidos do iOS/macOS e do Android, os textos de permissão, o manifesto, o nome do produto, o nome do `.app` no CI e as telas do Roma.
