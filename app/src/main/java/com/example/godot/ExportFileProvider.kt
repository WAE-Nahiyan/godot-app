package com.example.godot

import androidx.core.content.FileProvider

/**
 * Dedicated FileProvider subclass so our ZIP export paths never collide with
 * org.godotengine:godot's built-in FileProvider manifest declaration.
 */
class ExportFileProvider : FileProvider()
