# Third-party sources

Roma's original code remains GPL-3.0-or-later. This does not replace third-party licenses or copyright notices.

| Component | Pinned revision | License evidence |
| --- | --- | --- |
| [Bitchat Apple](https://github.com/permissionlesstech/bitchat) | `04995f68e470a18d1fc99f86fa326c2a87bab4f2` | Repository `LICENSE`: Unlicense; retain notices and package licenses. |
| [Bitchat Android](https://github.com/permissionlesstech/bitchat-android) | `01294db3f097922f4ba148c1a7186d6776391bbd` | Repository `LICENSE.md`: GPL version 3. README also claims public domain; do not rely on that conflicting summary to remove GPL terms. Individual source/dependency notices remain intact. |

The preparation script retains all source license files, original headers, dependency declarations and lockfiles. Generated applications include third-party components beyond these two repositories; this table is not a complete dependency-license audit.

Roma changes currently cover the installation identity, root presentation, Android private shutdown permission/action and Android download endpoints. BLE services, wire formats and cryptographic implementations remain unchanged by the overlays. Build manifests identify source revisions and overlay hashes.

Meshtastic protocol integration uses `org.meshtastic:protobufs:2.8.3` (GPL-3.0) and the official Apple `MeshtasticProtobufs` generated package from revision `6ae8269bf5df44526fe653b6ecb87b703d76a897`. The vendored Swift package retains the upstream GPL license and generated headers; its sole package-manifest change pins SwiftProtobuf to exactly 1.41.0 (Apache-2.0 runtime). The Kotlin SDK uses the Apache-2.0 Square Wire runtime. See `meshtastic.lock.json` and `apps/ios/overlay/localPackages/MeshtasticProtobufs/LICENSE`. No Meshtastic firmware or upstream full application is bundled. Complete dependency and distribution review before publishing production binaries or store releases; no production signing/release pipeline is enabled here.
