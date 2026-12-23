# TK 自动混剪 SaaS 部署说明

本目录是部署模板，实际发布包位于 `.codex-build/tk-auto-mix-release-*`。

## 发布代码来源

每次部署前必须先同步远端 `main`，保留本地其它改动，完成开发和验证后提交并推送到远端 `main`。正式打包前再次拉取并核对 `origin/main`，从该提交的干净源码构建发布包，记录提交号和制品 SHA-256。不得用未提交文件或落后的本地分支代替远端最新版本；远端发生并行更新时，先合并、验证并重新构建，不强推覆盖。

默认配音使用千问 `qwen3-tts-flash`。除 JAR 和 Web 外，同版本 `worker/app/qwen_tts.py` 必须部署到 `current/worker/app/`。在 `current/app/` 中确认 `python3 -I -B -c 'import requests'` 和 `ffmpeg -version` 可用。脚本路径可由 `tk.generation.qwen.worker-script` 覆盖。

生产使用 [qwen-tts.conf](systemd/qwen-tts.conf) 作为 `tk-yudao-prod.service.d/` 的配置。仅在服务器上将授权的 `QWEN_TTS_API_KEY` 值存为 `/etc/tk-yudao/qwen-tts-key`（root:root，目录 0700、文件 0600），不包含变量名或引号。密钥轮换时同步更新并重启 TK；不要引入其他应用的整个环境文件。非 systemd 环境可单独设置 `QWEN_TTS_API_KEY` 和 `QWEN_TTS_ENDPOINT=qianwen-beijing`。历史 MiniMax 请求改用 Cherry，原记录不改写；不支持的语种需改选渠道。

每个发布包必须包含 `tools/reference-video-download/` 和
`tools/subtitle/asr_faster_whisper.py`。安装前会运行
`scripts/validate-release.sh`；缺少脚本、Python 依赖或 faster-whisper 模型时，发布会直接失败，不会切换不完整版本。

## 服务器依赖

- Linux x86_64
- JDK 8 或 17
- Python 3.10+
- MySQL 8.x
- Redis 6+
- Nginx
- FFmpeg / FFprobe
- fontconfig（提供 `fc-scan`、`fc-match`）
- Noto CJK 字体：`NotoSansCJK-Regular.ttc`、`NotoSansCJK-Bold.ttc`、
  `NotoSerifCJK-Regular.ttc`、`NotoSerifCJK-Bold.ttc`，四个文件必须完整安装到字体目录并注册到 fontconfig

## TikTok Shop 沙盒商品写入

默认关闭。保持 `TIKTOK_SHOP_SELLER_ENVIRONMENT=TEST`，将 `TIKTOK_SHOP_SELLER_PRODUCT_WRITE_TEST_SHOP_ID` 设置为 Development Shops 显示的美国测试店铺 Shop ID。服务只接受这个店铺的商品写入。应用需要 Product Basic (`seller.product.basic`) 和 Product Modify (`seller.product.write`)，店铺需重新授权并确认实际获得权限。仓库列表只使用已授予的 `seller.logistics`；也可手填测试店铺仓库 ID。

本土测试店使用店铺商品接口。跨境测试店的本地刊登模式经 Partner Center 或 API 测试工具确认后，才设置 `TIKTOK_SHOP_SELLER_PRODUCT_WRITE_LOCAL_LISTING=true` 开放建品。部署后选择常规类目创建一个单 SKU 测试商品并记录商品 ID，再选择在售且无促销锁定的测试 SKU 改价并回查。产品和价格操作的用户、店铺和平台请求号记录在后端日志中。

## 目录约定

```bash
/opt/tk-auto-mix/
  backend/yudao-server.jar
  frontend/
  worker/
  tools/reference-video-download/
  tools/subtitle/
  sql/
  logs/
```

## 发布前校验

下载器和 ASR 的 Python 环境、模型缓存建议放在 release 之外的稳定目录，避免切换 release 时丢失：

```bash
export TK_RELEASE_RUNTIME_ROOT=/data/Tk/shared
export TK_SUBTITLE_FONTS_DIR=/usr/share/fonts/opentype/noto
bash deploy/scripts/validate-release.sh --write-manifest /path/to/release
```

`TK_SUBTITLE_FONTS_DIR` 必须与生效配置 `tk.generation.subtitle.fonts-dir` 一致；上述目录仅为示例，请按实际配置调整。校验会检查四个 TTC 文件的准确字体族、字重，以及 fontconfig 是否发生字体替换。

校验通过后再执行安装脚本：

```bash
APP_DIR=/data/Tk/releases/release-<id> \
TK_RELEASE_RUNTIME_ROOT=/data/Tk/shared \
TK_SUBTITLE_FONTS_DIR=/usr/share/fonts/opentype/noto \
bash deploy/scripts/install-release.sh /path/to/release
```

生产 systemd 模板还会在启动前检查下载脚本、ASR 脚本、虚拟环境和模型目录。校验失败时保留原有 `/data/Tk/current`，不要强行切换。

## 数据库初始化

先创建库：

```sql
CREATE DATABASE IF NOT EXISTS tk_auto_mix DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

然后按 `sql/` 内文件名顺序导入 TK 业务脚本。若服务器还没有若依/芋道基础系统表，需要先导入基础系统管理初始化脚本；当前仓库只包含 TK 业务 SQL 和测试用基础表脚本。

## 后端启动

推荐通过 systemd 管理：

```bash
sudo cp systemd/tk-yudao.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now tk-yudao
```

### 当前生产路径的后端开机自启

当前服务器生产目录为 `/data/Tk/current`，使用 `systemd/tk-yudao-prod.service`，不要直接套用上面的 `/opt/tk-auto-mix` 开发模板：

```bash
sudo cp systemd/tk-yudao-prod.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now tk-yudao-prod
sudo systemctl status tk-yudao-prod --no-pager
sudo journalctl -u tk-yudao-prod -n 100 --no-pager
```

如果后端当前由 `nohup` 手动运行，切换前先停止旧进程并确认 `127.0.0.1:48080` 已释放，再执行上述命令，避免端口冲突。切换后用 `systemctl is-enabled tk-yudao-prod`、`systemctl is-active tk-yudao-prod`、后端 HTTP 和 Nginx HTTP 检查服务状态。

生产环境需要在 service 中覆盖这些参数：

- MySQL 地址、用户名、密码、数据库名
- Redis 地址和密码
- `GEMINI_API_KEY`
- `DASHSCOPE_API_KEY`
- `FFMPEG_PATH`
- `FFPROBE_PATH`

## Worker 启动

```bash
cd /opt/tk-auto-mix/worker
python3 -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
sudo cp ../systemd/tk-worker.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now tk-worker
```

## Nginx

```bash
sudo cp nginx/tk-auto-mix.conf /etc/nginx/conf.d/
sudo nginx -t
sudo systemctl reload nginx
```

把模板中的 `server_name` 改成实际域名或公网 IP。
