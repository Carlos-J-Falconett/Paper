package com.paper.reader

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.feature.shelf.Book3D
import com.paper.reader.feature.shelf.OpeningBook3D
import com.paper.reader.feature.shelf.TitlePage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** Renders the 3D book at fixed poses and saves screenshots (app cache `book3d-shots/`). */
@RunWith(AndroidJUnit4::class)
class Book3DVisualTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun save(name: String) {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "book3d-shots").apply { mkdirs() }
        val image = composeRule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(dir, "$name.png")).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun renderPoses() {
        composeRule.setContent {
            Column(
                modifier = Modifier.fillMaxSize().background(Color(0xFFD9D8D2)).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(40.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(60.dp)) {
                    listOf(90f, 60f, 30f, 0f).forEach { turn ->
                        Box(Modifier.padding(start = 30.dp)) {
                            Book3D(
                                turnDegrees = turn,
                                coverWidth = 60.dp,
                                coverHeight = 90.dp,
                                thickness = 18.dp,
                                spine = {
                                    Box(Modifier.fillMaxSize().background(Color(0xFF9A4A33)).border(1.dp, Color.Black))
                                },
                                front = {
                                    Box(
                                        Modifier.fillMaxSize().background(Color(0xFFBFD3CF)).border(1.dp, Color.Black),
                                        contentAlignment = Alignment.Center
                                    ) { Text("F") }
                                }
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(70.dp)) {
                    listOf(0f, 60f, 120f, 168f).forEach { angle ->
                        Box(Modifier.padding(start = 60.dp)) {
                            OpeningBook3D(
                                openDegrees = { angle },
                                hingeOnRight = false,
                                page = { TitlePage(title = "The Long Strip", author = "A. Writer", modifier = Modifier.fillMaxSize()) },
                                modifier = Modifier.size(60.dp, 90.dp)
                            ) {
                                Box(
                                    Modifier.fillMaxSize().background(Color(0xFF4E6688)).border(1.dp, Color.Black),
                                    contentAlignment = Alignment.Center
                                ) { Text("C", color = Color.White) }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        save("poses")
    }
}
