// Builds the Android launcher icon from the iOS app icon so both apps look the same.
//
//   swift scripts/generate_icon.swift <path to iOS AppIcon.png (1024x1024)> app/src/main/res
//
// The iOS icon is a white "T" with a sound-wave cut on a dark gradient. Android adaptive icons
// need separate layers on a 108dp canvas, of which the launcher shows the centre 72dp through a
// circle, squircle or square mask. This script:
//   - models the dark gradient from the corners of the iOS icon and renders it over the full
//     108dp background layer (so launcher parallax never reveals an edge);
//   - keys the "T" out of the gradient into a transparent foreground layer, with colours solved
//     so that foreground over background reproduces the iOS pixels;
//   - maps the whole iOS square onto the visible 72dp, keeping the glyph at the same size as on
//     iOS and inside the 66dp safe zone;
//   - writes a monochrome layer (themed icons, Android 13+) and a status-bar icon from the glyph.

import AppKit
import CoreGraphics

let args = CommandLine.arguments
guard args.count == 3 else {
    FileHandle.standardError.write("usage: swift generate_icon.swift <AppIcon.png> <res dir>\n".data(using: .utf8)!)
    exit(2)
}
let resDir = URL(fileURLWithPath: args[2])
guard let nsImage = NSImage(contentsOfFile: args[1]),
      let sourceImage = nsImage.cgImage(forProposedRect: nil, context: nil, hints: nil) else {
    fatalError("cannot read \(args[1])")
}

let S = sourceImage.width
let colorSpace = CGColorSpace(name: CGColorSpace.sRGB)!

// MARK: - Source pixels

var src = [UInt8](repeating: 0, count: S * S * 4)
src.withUnsafeMutableBytes { buffer in
    let ctx = CGContext(data: buffer.baseAddress, width: S, height: S, bitsPerComponent: 8, bytesPerRow: S * 4,
                        space: colorSpace, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    ctx.draw(sourceImage, in: CGRect(x: 0, y: 0, width: S, height: S))
}

struct RGB { var r, g, b: Double }
func + (a: RGB, b: RGB) -> RGB { RGB(r: a.r + b.r, g: a.g + b.g, b: a.b + b.b) }
func * (a: RGB, k: Double) -> RGB { RGB(r: a.r * k, g: a.g * k, b: a.b * k) }
func luma(_ c: RGB) -> Double { 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b }

func pixel(_ x: Int, _ y: Int) -> RGB {
    let i = (y * S + x) * 4
    return RGB(r: Double(src[i]) / 255, g: Double(src[i + 1]) / 255, b: Double(src[i + 2]) / 255)
}

// MARK: - Background: bilinear gradient through the four corner colours (extrapolates past the edges)

let patch = 48
func patchMean(_ x0: Int, _ y0: Int) -> RGB {
    var sum = RGB(r: 0, g: 0, b: 0)
    for y in y0..<(y0 + patch) { for x in x0..<(x0 + patch) { sum = sum + pixel(x, y) } }
    return sum * (1.0 / Double(patch * patch))
}
let tl = patchMean(0, 0), tr = patchMean(S - patch, 0)
let bl = patchMean(0, S - patch), br = patchMean(S - patch, S - patch)
let c0 = Double(patch) / 2, span = Double(S - patch)

/// Background colour at source coordinates (may lie outside the source square).
func background(_ x: Double, _ y: Double) -> RGB {
    let u = (x - c0) / span, v = (y - c0) / span
    let top = tl * (1 - u) + tr * u
    let bottom = bl * (1 - u) + br * u
    return top * (1 - v) + bottom * v
}

// How well the model fits away from the glyph (reported so a bad fit is noticed)
var worst = 0.0
for y in stride(from: 0, to: S, by: 4) {
    for x in stride(from: 0, to: S, by: 4) where x < 180 || x > 860 || y < 180 || y > 860 {
        let d = abs(luma(pixel(x, y)) - luma(background(Double(x), Double(y))))
        worst = max(worst, d)
    }
}
print(String(format: "background model: worst luma error %.4f away from the glyph", worst))

// MARK: - Foreground: key the glyph out of the gradient

let white: RGB = {
    var sum = RGB(r: 0, g: 0, b: 0), n = 0.0
    for y in 0..<S { for x in 0..<S { let p = pixel(x, y); if luma(p) > 0.9 { sum = sum + p; n += 1 } } }
    return sum * (1 / max(1, n))
}()
let noiseFloor = min(0.05, worst * 2 + 0.01)

var fg = [UInt8](repeating: 0, count: S * S * 4)       // premultiplied RGBA
var mono = [UInt8](repeating: 0, count: S * S * 4)     // white, glyph alpha
var minX = S, minY = S, maxX = 0, maxY = 0
for y in 0..<S {
    for x in 0..<S {
        let p = pixel(x, y)
        let b = background(Double(x), Double(y))
        var a = (luma(p) - luma(b)) / max(0.05, luma(white) - luma(b))
        a = min(1, max(0, (a - noiseFloor) / (1 - noiseFloor)))
        guard a > 0 else { continue }
        // Colour that reproduces the source pixel when composited over the modelled background
        var c = a < 0.1 ? white : (p + b * -(1 - a)) * (1 / a)
        c = RGB(r: min(1, max(0, c.r)), g: min(1, max(0, c.g)), b: min(1, max(0, c.b)))
        let i = (y * S + x) * 4
        fg[i] = UInt8((c.r * a * 255).rounded()); fg[i + 1] = UInt8((c.g * a * 255).rounded())
        fg[i + 2] = UInt8((c.b * a * 255).rounded()); fg[i + 3] = UInt8((a * 255).rounded())
        // Monochrome icons are flat silhouettes: the bevel's partial alpha becomes solid, edges stay smooth
        let m = UInt8((min(1, max(0, (a - 0.3) / 0.25)) * 255).rounded())
        mono[i] = m; mono[i + 1] = m; mono[i + 2] = m; mono[i + 3] = m
        if a > 0.5 { minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y) }
    }
}
print("glyph bounds in source: x \(minX)...\(maxX), y \(minY)...\(maxY)")

func makeImage(_ bytes: inout [UInt8], width: Int, height: Int) -> CGImage {
    bytes.withUnsafeMutableBytes { buffer in
        CGContext(data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
                  space: colorSpace, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!.makeImage()!
    }
}
let fgImage = makeImage(&fg, width: S, height: S)
let monoImage = makeImage(&mono, width: S, height: S)

// The background layer covers 108dp = 1.5 x the source square
let bgSize = S * 3 / 2
var bgBytes = [UInt8](repeating: 255, count: bgSize * bgSize * 4)
for y in 0..<bgSize {
    for x in 0..<bgSize {
        let c = background(Double(x) - Double(S) / 4, Double(y) - Double(S) / 4)
        let i = (y * bgSize + x) * 4
        bgBytes[i] = UInt8((min(1, max(0, c.r)) * 255).rounded())
        bgBytes[i + 1] = UInt8((min(1, max(0, c.g)) * 255).rounded())
        bgBytes[i + 2] = UInt8((min(1, max(0, c.b)) * 255).rounded())
    }
}
let bgImage = makeImage(&bgBytes, width: bgSize, height: bgSize)

// MARK: - Output

func writePNG(_ draw: (CGContext, Int) -> Void, size: Int, to url: URL) {
    let ctx = CGContext(data: nil, width: size, height: size, bitsPerComponent: 8, bytesPerRow: 0, space: colorSpace,
                        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    ctx.interpolationQuality = .high
    draw(ctx, size)
    let rep = NSBitmapImageRep(cgImage: ctx.makeImage()!)
    try! FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    try! rep.representation(using: .png, properties: [:])!.write(to: url)
}

let densities: [(String, Double)] = [("mdpi", 1), ("hdpi", 1.5), ("xhdpi", 2), ("xxhdpi", 3), ("xxxhdpi", 4)]
for (name, scale) in densities {
    let layer = Int(108 * scale)
    let visible = CGFloat(72 * scale)
    let inset = (CGFloat(layer) - visible) / 2
    let mipmap = resDir.appendingPathComponent("mipmap-\(name)")
    writePNG({ ctx, n in ctx.draw(bgImage, in: CGRect(x: 0, y: 0, width: n, height: n)) },
             size: layer, to: mipmap.appendingPathComponent("ic_launcher_background.png"))
    writePNG({ ctx, _ in ctx.draw(fgImage, in: CGRect(x: inset, y: inset, width: visible, height: visible)) },
             size: layer, to: mipmap.appendingPathComponent("ic_launcher_foreground.png"))
    writePNG({ ctx, _ in ctx.draw(monoImage, in: CGRect(x: inset, y: inset, width: visible, height: visible)) },
             size: layer, to: mipmap.appendingPathComponent("ic_launcher_monochrome.png"))

    // Status-bar icon: the glyph alone, fitted into 20dp of a 24dp canvas
    let canvas = Int(24 * scale)
    let box = 20 * scale
    let gw = Double(maxX - minX + 1), gh = Double(maxY - minY + 1)
    let k = box / max(gw, gh)
    let w = Double(S) * k
    let x = (Double(canvas) - gw * k) / 2 - Double(minX) * k
    let yTop = (Double(canvas) - gh * k) / 2 - Double(minY) * k
    // CoreGraphics y runs upwards: place the source so its glyph box is centred
    let y = Double(canvas) - yTop - w
    writePNG({ ctx, _ in ctx.draw(monoImage, in: CGRect(x: x, y: y, width: w, height: w)) },
             size: canvas, to: resDir.appendingPathComponent("drawable-\(name)/ic_stat_tootspeak.png"))
}
print("wrote launcher layers and status-bar icons to \(resDir.path)")
