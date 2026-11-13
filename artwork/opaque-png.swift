// Flattens a rendered icon to an opaque RGB PNG for the iOS asset catalog.
// Usage: swift opaque-png.swift <input PNG> <output PNG>
import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

guard CommandLine.arguments.count == 3 else {
    fatalError("Expected input and output PNG paths")
}
let sourceURL = URL(fileURLWithPath: CommandLine.arguments[1])
let targetURL = URL(fileURLWithPath: CommandLine.arguments[2])
guard let source = CGImageSourceCreateWithURL(sourceURL as CFURL, nil),
      let icon = CGImageSourceCreateImageAtIndex(source, 0, nil),
      let colorSpace = CGColorSpace(name: CGColorSpace.sRGB),
      let context = CGContext(
          data: nil, width: icon.width, height: icon.height,
          bitsPerComponent: 8, bytesPerRow: 0, space: colorSpace,
          bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
      ) else {
    fatalError("Could not read the icon")
}
let bounds = CGRect(x: 0, y: 0, width: icon.width, height: icon.height)
context.setFillColor(red: 16.0 / 255, green: 24.0 / 255, blue: 41.0 / 255, alpha: 1)
context.fill(bounds)
context.draw(icon, in: bounds)
guard let rendered = context.makeImage(),
      let output = CGImageDestinationCreateWithURL(targetURL as CFURL, UTType.png.identifier as CFString, 1, nil) else {
    fatalError("Could not create the output image")
}
CGImageDestinationAddImage(output, rendered, nil)
guard CGImageDestinationFinalize(output) else {
    fatalError("Could not write the output image")
}
