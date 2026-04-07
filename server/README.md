# OpenClaw Location Bridge Server

一个极简后端，用来接收 Android 定位桥上报的位置，并允许云端 OpenClaw 主动请求一次新的精确定位。

## 环境变量
- `BRIDGE_AUTH_TOKEN`：生产环境必填，Android 端和查询端都要使用同一个 Bearer Token
- `PORT`：默认 `8083`
- `LOCATION_DATA_FILE`：位置状态文件路径，默认 `./data/location-bridge-state.json`
- `ALLOW_INSECURE_NO_AUTH=1`：仅限本机开发调试，不建议公网使用

## 启动
```bash
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
export BRIDGE_AUTH_TOKEN='replace-me'
./run.sh
```

## 核心接口
- `GET /health`
- `POST /api/location/update`
- `GET /api/location/latest?device_id=...`
- `GET /api/devices`
- `POST /api/location/request`
- `GET /api/device/commands?device_id=...`
- `POST /api/device/commands/{id}/complete`

## 地址反解
这个仓库默认负责**坐标采集和调度**。
如果你想让云端 OpenClaw 拿到“真实中文地址”，建议在服务端或查询脚本侧接一个逆地理编码服务（例如高德、滴滴或你自己的地址解析服务）。

注意：Android 端上传的是 **GPS/WGS84** 坐标；如果你要把它交给国内地图服务做逆地理编码，应该先做 **WGS84 → GCJ-02** 转换，否则在中国大陆常见会偏移数百米。
