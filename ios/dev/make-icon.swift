#!/usr/bin/env swift
// Draws the app icon (the pie mark from Android's ic_launcher_foreground.xml) into AppIcon.appiconset:
//   swift ios/dev/make-icon.swift
// Light is white on the launcher ink #17181A (opaque: the App Store rejects alpha). Dark is the mark alone (iOS supplies
// the backdrop). Tinted is grayscale on black (iOS colors it).
import AppKit

let size = 1024
/// The mark's 24-unit box as a share of the icon: about what Android's launcher shows.
let box = 0.72
let out = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
    .appendingPathComponent("../QualitySpend/Resources/Assets.xcassets/AppIcon.appiconset").standardized

func draw(_ name: String, background: String?) throws {
    let scale = Double(size) * box / 24, inset = Double(size) * (1 - box) / 2
    let svg = """
    <svg xmlns="http://www.w3.org/2000/svg" width="\(size)" height="\(size)" viewBox="0 0 \(size) \(size)">
    \(background.map { "<rect width=\"\(size)\" height=\"\(size)\" fill=\"\($0)\"/>" } ?? "")
    <g transform="translate(\(inset) \(inset)) scale(\(scale))" fill="none" stroke="#FFFFFF" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round">
    <path d="M21,13a9,9 0 1,1 -10,-10v10z"/><path d="M14.5,3.2A9,9 0 0,1 20.8,9.5H14.5z"/>
    </g></svg>
    """
    let alpha = background == nil ? CGImageAlphaInfo.premultipliedLast : .noneSkipLast
    guard let image = NSImage(data: Data(svg.utf8)),
          let ctx = CGContext(data: nil, width: size, height: size, bitsPerComponent: 8, bytesPerRow: 0,
                              space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: alpha.rawValue) else { fatalError("can't draw \(name)") }
    NSGraphicsContext.current = NSGraphicsContext(cgContext: ctx, flipped: false)
    image.draw(in: NSRect(x: 0, y: 0, width: size, height: size))
    guard let cg = ctx.makeImage(), let png = NSBitmapImageRep(cgImage: cg).representation(using: .png, properties: [:]) else { fatalError("can't encode \(name)") }
    try png.write(to: out.appendingPathComponent(name))
}

try draw("AppIcon.png", background: "#17181A")
try draw("AppIcon-dark.png", background: nil)
try draw("AppIcon-tinted.png", background: "#000000")
