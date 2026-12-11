// 영화관 마이크：给影视站录音用的小助手应用
// launchd 拉起的 node / ffmpeg 拿不到麦克风权限（系统直接拒绝、不弹窗），
// 所以由这个 .app 申请一次麦克风权限，再代为运行 ffmpeg 录音。
// 用法：open -n -g -a YingshiMic.app --args <ffmpeg> <麦克风名> <输出 pcm> <状态文件>
// 状态文件：写 "pid <ffmpeg 进程号>" 表示在录；写 "denied" 表示没有麦克风权限
import AVFoundation
import Foundation

let args = CommandLine.arguments
guard args.count >= 5 else { exit(2) }
let ffmpeg = args[1], mic = args[2], out = args[3], status = args[4]

func write(_ s: String) { try? s.write(toFile: status, atomically: true, encoding: .utf8) }

let sem = DispatchSemaphore(value: 0)
var granted = false
switch AVCaptureDevice.authorizationStatus(for: .audio) {
case .authorized: granted = true
case .notDetermined:
    AVCaptureDevice.requestAccess(for: .audio) { ok in granted = ok; sem.signal() }
    sem.wait()
default: granted = false
}
if !granted { write("denied"); exit(1) }

let p = Process()
p.executableURL = URL(fileURLWithPath: ffmpeg)
p.arguments = ["-hide_banner", "-loglevel", "error", "-f", "avfoundation", "-i", ":\(mic)",
               "-ac", "1", "-ar", "16000", "-f", "s16le", "-y", out]
do { try p.run() } catch { write("error"); exit(1) }
write("pid \(p.processIdentifier)")
// 自己被结束时顺手带走 ffmpeg
signal(SIGTERM) { _ in exit(0) }
atexit { if p.isRunning { p.terminate() } }
p.waitUntilExit()
exit(0)
