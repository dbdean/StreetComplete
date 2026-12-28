package de.westnordost.streetcomplete.ui.opening_hours_photo

import java.io.File

private const val DIRECTORY = "opening_hours_photo"
private const val PREFIX = "sign_"
private const val SUFFIX = ".jpg"

/** The photos of signs, which only exist in the cache and only while the form is open. */
class OpeningHoursPhotoFiles(cacheDir: File) {
    private val directory = File(cacheDir, DIRECTORY)

    /** A new empty file for the camera app to write to */
    fun create(): File {
        check(directory.mkdirs() || directory.isDirectory)
        return File.createTempFile(PREFIX, SUFFIX, directory)
    }

    /** The file with the given [name], which doesn't necessarily exist (anymore), or null if it can't
     *  be one that has been [create]d here */
    fun get(name: String): File? = if (nameRegex.matches(name)) File(directory, name) else null

    /** Delete photos last touched before [timestamp] (epoch milliseconds), by default all.
     *  @param except name of the only photo to keep */
    fun deleteAll(timestamp: Long = Long.MAX_VALUE, except: String? = null) {
        directory.listFiles()?.forEach {
            if (it.isFile && nameRegex.matches(it.name) && it.name != except && it.lastModified() < timestamp) {
                it.delete()
            }
        }
    }

    companion object {
        private val nameRegex = Regex(Regex.escape(PREFIX) + "[A-Za-z0-9-]+" + Regex.escape(SUFFIX))

        private const val ABANDONED_AFTER = 60 * 60 * 1000L

        /** To be called on app start, for the case that the app has been killed while the form was
         *  open. Not all are deleted because this may just have happened while the user takes a
         *  photo, in which case it is about to be used. */
        fun deleteAbandoned(cacheDir: File, now: Long = System.currentTimeMillis()) {
            OpeningHoursPhotoFiles(cacheDir).deleteAll(now - ABANDONED_AFTER)
        }
    }
}
