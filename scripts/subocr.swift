// 认一张截图里的字幕（中英都要），给看剧学英语讲解栏用；macOS 自带 Vision，不联网不花钱
// 用法：subocr 截图.jpg   输出画面下半部分居中的文字，从上到下一行一条
import AppKit
import Vision

guard CommandLine.arguments.count > 1,
      let img = NSImage(contentsOfFile: CommandLine.arguments[1]),
      let cg = img.cgImage(forProposedRect: nil, context: nil, hints: nil) else { exit(1) }
let req = VNRecognizeTextRequest()
req.recognitionLevel = .accurate
req.recognitionLanguages = ["zh-Hans", "en-US"]
req.usesLanguageCorrection = true
try? VNImageRequestHandler(cgImage: cg).perform([req])
let lines = (req.results ?? [])
    .filter { $0.confidence > 0.2 }
    // Vision 的坐标原点在左下：字幕在下半部分、居中（两边的台标、角标水印丢掉）
    .filter { $0.boundingBox.midY < 0.45 && abs($0.boundingBox.midX - 0.5) < 0.2 }
    .sorted { $0.boundingBox.minY > $1.boundingBox.minY }
    .compactMap { $0.topCandidates(1).first?.string }
for l in lines { print(l) }
