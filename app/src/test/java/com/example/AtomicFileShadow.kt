package com.example

import android.util.AtomicFile
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Match Android's replacing rename on Windows hosts, where File.renameTo cannot replace a file. */
@Implements(AtomicFile::class, minSdk = 29)
class AtomicFileShadow {
    companion object {
        @JvmStatic
        @Implementation
        fun rename(source: File, destination: File) {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
