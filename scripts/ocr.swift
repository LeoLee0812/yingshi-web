// 识别视频截图里的中文字幕（macOS 自带 Vision，不联网不花钱）
// 用法：ocr 步长 图1.jpg 图2.jpg …   每张输出一行「序号\t文字\t顶边」，没字就是空
// 顶边 = 认出来的字幕最上面一行的上沿，离图片顶部的比例（0~1），用来把韩语字幕摆在它上面
// 先每隔「步长」张看一张；前后两张文字不一样，才到中间对半细查，找准字幕是哪一张换的。
// 这样时间能精确到每一张，识别量却只比「隔几张看一张」多一点
// 步长给负数 = 快版：不细查，中间的就近沿用，先求快
import AppKit
import Vision

let W = 160, H = 40
func thumb(_ cg: CGImage) -> [UInt8] {
    var px = [UInt8](repeating: 0, count: W * H)
    let ctx = CGContext(data: &px, width: W, height: H, bitsPerComponent: 8, bytesPerRow: W,
                        space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)!
    ctx.interpolationQuality = .medium
    ctx.draw(cg, in: CGRect(x: 0, y: 0, width: W, height: H))
    return px
}

// 看变化最大的那一点，不看平均：短字幕只占一小块，取平均会被大片不动的背景冲淡，把换字幕当成没换
func same(_ a: [UInt8], _ b: [UInt8]) -> Bool {
    for i in 0..<a.count where abs(Int(a[i]) - Int(b[i])) > 12 { return false }
    return true
}

func hans(_ s: String) -> Int { s.unicodeScalars.filter { (0x4E00...0x9FFF).contains($0.value) || (0x3400...0x4DBF).contains($0.value) }.count }
func latin(_ s: String) -> Int { s.unicodeScalars.filter { $0.isASCII && CharacterSet.alphanumerics.contains($0) }.count }

struct Res { var text = ""; var top = "" }
let arg = Int(CommandLine.arguments[1]) ?? 1
let step = max(1, abs(arg))
let quick = arg < 0
let paths = Array(CommandLine.arguments.dropFirst(2))
var done = [Res?](repeating: nil, count: paths.count)
var last: (px: [UInt8], res: Res)? = nil

func look(_ i: Int) -> Res {
    if let r = done[i] { return r }
    return autoreleasepool {
        guard let img = NSImage(contentsOfFile: paths[i]),
              let cg = img.cgImage(forProposedRect: nil, context: nil, hints: nil) else { done[i] = Res(); return Res() }
        let px = thumb(cg)
        if let l = last, same(l.px, px) { done[i] = l.res; return l.res }
        let req = VNRecognizeTextRequest()
        req.recognitionLevel = .accurate
        req.recognitionLanguages = ["zh-Hans", "zh-Hant", "en-US"]
        req.usesLanguageCorrection = true
        try? VNImageRequestHandler(cgImage: cg).perform([req])
        let obs = (req.results ?? [])
            // Vision 只给 0.3 / 0.5 / 1 三档，带破折号、省略号的正常台词常常只有 0.3，不能按「大于 0.3」扔掉
            .filter { $0.confidence > 0.2 }
            // 字幕都是居中的：文字块中心偏到两边的（右下角赌博广告、台标、角标水印）丢掉
            .filter { abs($0.boundingBox.midX - 0.5) < 0.16 }
            .sorted { $0.boundingBox.minY > $1.boundingBox.minY }
        // 只要带汉字的那几行（双语字幕的英文行、字母数字都丢掉）
        var lines = obs.compactMap { o in o.topCandidates(1).first.map { (s: $0.string, box: o.boundingBox) } }.filter { hans($0.s) > 0 }
        // 单字台词（「好」「嗯」）要几乎正中才算，免得把画面里的零星字当台词
        lines = lines.filter { hans($0.s) > 1 || latin($0.s) > 1 || abs($0.box.midX - 0.5) < 0.04 }
        // 下面还有一行中文时，上面那行要是数字字母居多，是画面里的门牌、招牌
        lines = lines.enumerated().filter { $0.offset == lines.count - 1 || hans($0.element.s) >= latin($0.element.s) }.map { $0.element }
        // 中文行用来翻译；顶边算所有居中文字（含下面的英文行）里最靠上的那行
        var r = Res()
        if let first = lines.first {
            let top = obs.map { $0.boundingBox }.filter { $0.minY <= first.box.maxY }.map { $0.maxY }.max() ?? first.box.maxY
            r.text = lines.map { $0.s }.joined(separator: " ").replacingOccurrences(of: "\t", with: " ")
            r.top = String(format: "%.3f", 1 - top)
        }
        last = (px, r)
        done[i] = r
        return r
    }
}

func refine(_ a: Int, _ b: Int) {
    let x = look(a), y = look(b)
    if b - a < 2 { return }
    if quick { for k in (a + 1)..<b { done[k] = k - a < b - k ? x : y }; return }
    if x.text == y.text { for k in (a + 1)..<b { done[k] = x }; return }
    let m = (a + b) / 2
    _ = look(m)
    refine(a, m)
    refine(m, b)
}

if !paths.isEmpty {
    var marks = Array(stride(from: 0, to: paths.count, by: step))
    if marks.last! != paths.count - 1 { marks.append(paths.count - 1) }
    for m in marks { _ = look(m) }
    for (a, b) in zip(marks, marks.dropFirst()) { refine(a, b) }
}
for (i, r) in done.enumerated() { print("\(i)\t\(r?.text ?? "")\t\(r?.top ?? "")") }
