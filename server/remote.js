// 手机当遥控输入：手机扫投影仪上的二维码打开 /remote，输入片名提交，
// 服务端用 SSE 推给所有开着的电视端，电视直接跳到搜索结果
import QRCode from 'qrcode';

const clients = new Set();

export function events(req, res) {
  res.writeHead(200, {
    'content-type': 'text/event-stream; charset=utf-8',
    'cache-control': 'no-store',
    connection: 'keep-alive',
  });
  res.write('retry: 3000\n\n');
  clients.add(res);
  // 隔一会儿发个心跳，免得热点 / 路由把空闲连接掐掉
  const beat = setInterval(() => res.write(': ping\n\n'), 25000);
  req.on('close', () => { clearInterval(beat); clients.delete(res); });
}

export function send(msg) {
  const data = `data: ${JSON.stringify(msg)}\n\n`;
  for (const c of clients) c.write(data);
  return clients.size;
}

export async function qrSvg(text) {
  return QRCode.toString(text, { type: 'svg', margin: 1, errorCorrectionLevel: 'M', color: { dark: '#3b2a1e', light: '#f3ebdb' } });
}
