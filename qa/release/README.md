# 正式发布

## GitHub Actions

- `build.yml` 在 main 提交和 Pull Request 中只构建独立 Debug 包，不读取正式签名。
- `release.yml` 在推送 `vMAJOR.MINOR.PATCH` 标签时构建和发布正式版，也可手动选择已存在的标签重试。
- 标签必须指向 main 中的提交，并与 `app/build.gradle` 的版本、`docs/CHANGELOG.md` 的条目一致。签名前完成这些检查。
- 构建作业只有仓库读取权限。密钥以 Repository Secrets 提供，在运行器临时目录还原，结束时删除，不提交到 Git 或上传到构建产物。
- 独立发布作业只有已验证的公开文件，没有签名秘密；仅此作业拥有 `contents: write`。发布工具读取可信 main 的最新修正，附件仍来自指定标签的构建，并核对该标签的源提交；因此修复发布工具后无需移动旧标签或重新签名附件。

需要配置以下 Actions Repository Secrets：

| 名称 | 内容 |
| --- | --- |
| `KONGYE_RELEASE_KEYSTORE_BASE64` | 原 PKCS#12 发布密钥文件的单行 Base64 |
| `KONGYE_RELEASE_STORE_PASSWORD` | 密钥库密码 |
| `KONGYE_RELEASE_KEY_ALIAS` | 原签名别名 |
| `KONGYE_RELEASE_KEY_PASSWORD` | 对应私钥密码 |

发布证书的公开 SHA-256 固定在 `release.py`，与已发布 v1.0.28 的证书一致。构建前检查密钥证书，构建后检查 APK 的证书、正式包名、版本、非 debuggable 状态及两种原生架构，避免将测试签名或测试包发布为正式版。

输出为 `KongyeLocation-版本.apk` 与 `SHA256SUMS-版本.txt`。更新说明从 CHANGELOG 对应版本提取，不单独维护另一份发布文案。先创建草稿并上传、校验附件，再发布稳定版本。可继续完成同标签的匹配草稿；已有公开版本或无关附件不会被覆盖。

创建草稿后若发行列表暂时未返回它，自动按 `2、4、8、16、30` 秒等待重查，最多查询 6 次，累计等待不超过 60 秒（不含 API 请求自身的耗时）。重查不会再次创建草稿；权限错误、无效响应、多个同名草稿、无关附件或校验错误仍立即停止，不做自动重试。超过上限仍未出现时保留匹配草稿和已验证构建，可按下方流程续发，不移动标签或替换已公开附件。

### 发布失败后恢复

若构建和签名校验已成功，但发布失败，可以手动运行 `release.yml`，填写原标签和成功构建的 `build_run_id`。此模式跳过编译与签名，下载那一轮的已验证附件，再继续完成匹配草稿；不加载签名秘密，不移动标签。

```sh
gh workflow run release.yml --ref main -f tag=v1.0.29 \
  -f build_run_id="$SUCCESSFUL_BUILD_RUN_ID"
```

只接受本发布工作流的已完成运行，要求源提交属于 main、build 作业成功，且证书检查与附件上传步骤成功。Pull Request、其他工作流、未经校验的产物和不匹配的源提交会被拒绝。草稿通过已认证的发行列表查询，不使用仅能查找公开版本的按标签接口。

## 本地构建

通过环境变量提供签名，不在命令行参数或仓库中写入密码：

```sh
# 在受保护的本地环境中设置这些变量，不把其值写入脚本或版本控制。
export KONGYE_RELEASE_KEYSTORE_PATH=/path/to/original.p12
export KONGYE_RELEASE_STORE_PASSWORD
export KONGYE_RELEASE_KEY_ALIAS
export KONGYE_RELEASE_KEY_PASSWORD
bash ./gradlew :app:assembleRelease testDebugUnitTest :app:checkReleaseCloneNames \
  :lib:checkReleaseNativeExtraction :lib:checkReleaseSharedFiles --console=plain
python3 -I qa/release/release.py package v1.0.29 --output build/release
```

未设置密钥路径时仍使用 Git 忽略的 `signing/kongye-original.p12`；Release 的签名密码和别名必须通过环境提供，不回退至调试签名。普通 Debug 不依赖这些秘密。

## 回归检查

```sh
python3 -I qa/release/test_release.py
```

检查版本一致、更新说明范围、签名指纹、秘密缺失与错误签名清理、0600 文件权限、输出校验和，以及拒绝调试包身份和路径替换。测试只使用合成文件，不连接 GitHub、不读取真实发布密钥。
