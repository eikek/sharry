package sharry.store

import cats.effect.IO
import fs2.Stream

import sharry.common.*

import binny.Hint
import munit.FunSuite

/** Regression test for #1852: on H2 (PostgreSQL mode) the length computed from the stored
  * chunks counts characters instead of bytes, so files inserted via `FileStore.insert`
  * got a wrong (too small) length.
  */
class FileStoreInsertLengthTest extends FunSuite with StoreFixture {

  // bytes >= 0x80 are the ones miscounted when interpreted as characters
  private def bytes(n: Int): Array[Byte] =
    Array.tabulate(n)(i => (0x80 + (i * 31) % 128).toByte)

  test("insert stores the real byte length") {
    // more than one chunk (chunk size in the fixture is 64k)
    val data = bytes(200000)
    withStore { store =>
      for {
        meta <- store.fileStore.insert(
          Stream.emits(data.toSeq).covary[IO],
          Hint.none,
          Timestamp.Epoch
        )
        stored <- store.fileStore.findMeta(meta.id).value
      } yield {
        assertEquals(meta.length, ByteSize(data.length.toLong))
        assertEquals(stored.map(_.length), Some(ByteSize(data.length.toLong)))
      }
    }
  }
}
