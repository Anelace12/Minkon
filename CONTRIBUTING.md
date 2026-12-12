# 参与 Minkon 开发 / Contributing to Minkon

在 [Issues](https://github.com/Anelace12/Minkon/issues) 提交问题时，请提供版本、机型、固件、显示模式、来源类型和复现步骤。请勿附上 API Key、账号、私人地址、书名或原始备份。有关残影或刷新方向的问题，请说明实体屏幕上的观察结果。

从 `main` 创建分支。按 [开发手册](AGENTS.md) 准备 JDK 17、Android SDK、NDK 和 CMake。使用独立 Debug 安装与合成书库，勿将本机签名材料或用户数据提交到仓库。

```sh
python3 tools/update_agents_doc.py --check
python3 tools/check_release.py
./gradlew :app:testDebugUnitTest :app:assembleDebug :settings-entry:assembleDebug -PkomihoAbi=arm64-v8a
```

提交 PR 时说明用户遇到的问题、解决方式及验证范围。新增文案请同时提供简体中文、繁体中文和英文，并在黑白模式下检查选中态和可读性。新增依赖请核对 [第三方声明](THIRD_PARTY.md)。

## English

Report reproducible issues in [Minkon Issues](https://github.com/Anelace12/Minkon/issues). Include the app version, device, firmware, display mode, source type and steps. Remove private titles, addresses, accounts and credentials. Describe physical panel behavior separately from screenshots.

Branch from `main`, follow the [build guide](AGENTS.md) and run the checks above. Use the separate debug install and synthetic libraries. Keep signing material and personal data out of commits. Describe the user problem and test coverage in the PR. Include Simplified Chinese, Traditional Chinese and English strings. Verify monochrome controls and review [third-party notices](THIRD_PARTY.md) for new dependencies.
