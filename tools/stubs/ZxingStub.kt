// Local type-check stub only. The real implementation is the pinned Maven artifact.
package com.google.zxing

class BinaryBitmap(binarizer: Any)
class MultiFormatReader {
    fun decode(bitmap: BinaryBitmap, hints: Map<*, *>): Result = Result("")
    fun reset() {}
}
class Result(val text: String)
class PlanarYUVLuminanceSource(
    data: ByteArray, width: Int, height: Int, left: Int, top: Int,
    destWidth: Int, destHeight: Int, reverseHorizontal: Boolean
)
class RGBLuminanceSource(width: Int, height: Int, pixels: IntArray)
enum class DecodeHintType { POSSIBLE_FORMATS }
enum class BarcodeFormat { QR_CODE }
