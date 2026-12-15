// 识别视频截图里的中文字幕（macOS 自带 Vision，不联网不花钱）
// 用法：ocr 图1.jpg 图2.jpg …   每张输出一行「序号\t文字\t顶边」，没字就是空
// 顶边 = 认出来的字幕最上面一行的上沿，离图片顶部的比例（0~1），用来把韩语字幕摆在它上面
// 相邻两张画面几乎一样（字幕没换）就直接沿用上一张的结果，省掉大半识别时间
import AppKit
import Vision

func thumb(_ cg: CGImage) -> [UInt8] {
    let w = 64, h = 16
    var px = [UInt8](repeating: 0, count: w * h)
    let ctx = CGContext(data: &px, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w,
                        space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)!
    ctx.interpolationQuality = .low
    ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
    return px
}

func diff(_ a: [UInt8], _ b: [UInt8]) -> Double {
    var s = 0
    for i in 0..<a.count { s += abs(Int(a[i]) - Int(b[i])) }
    return Double(s) / Double(a.count)
}

// 只要带汉字的那几行（双语字幕的英文行、角标水印的字母数字都丢掉）
let han = try! NSRegularExpression(pattern: "\\p{Han}")
func hasHan(_ s: String) -> Bool { han.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil }

var prev: [UInt8]? = nil
var prevText = ""
var prevTop = ""
for (i, path) in CommandLine.arguments.dropFirst().enumerated() {
    guard let img = NSImage(contentsOfFile: path),
          let cg = img.cgImage(forProposedRect: nil, context: nil, hints: nil) else { print("\(i)\t"); continue }
    let t = thumb(cg)
    if let p = prev, diff(p, t) < 2.0 { print("\(i)\t\(prevText)\t\(prevTop)"); continue }
    let req = VNRecognizeTextRequest()
    req.recognitionLevel = .accurate
    req.recognitionLanguages = ["zh-Hans", "zh-Hant", "en-US"]
    req.usesLanguageCorrection = true
    try? VNImageRequestHandler(cgImage: cg).perform([req])
    let obs = (req.results ?? [])
        .filter { $0.confidence > 0.3 }
        // 字幕都是居中的：文字块中心偏到两边的（右下角赌博广告、台标、角标水印）丢掉
        .filter { abs($0.boundingBox.midX - 0.5) < 0.16 }
        .sorted { $0.boundingBox.minY > $1.boundingBox.minY }
    // 中文行用来翻译；顶边算所有居中文字（含下面的英文行）里最靠上的那行
    let lines = obs.compactMap { $0.topCandidates(1).first?.string }.filter(hasHan)
    let top = lines.isEmpty ? "" : String(format: "%.3f", 1 - (obs.map { $0.boundingBox.maxY }.max() ?? 0))
    prev = t
    prevText = lines.joined(separator: " ").replacingOccurrences(of: "\t", with: " ")
    prevTop = top
    print("\(i)\t\(prevText)\t\(top)")
}
