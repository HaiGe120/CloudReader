package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.reader.*
import io.github.haige120.cloudreader.core.agent.AgentConnection
import io.github.haige120.cloudreader.core.agent.AgentState
import io.github.haige120.cloudreader.core.application.AppDestination
import io.github.haige120.cloudreader.core.application.ReadingTimer
import io.github.haige120.cloudreader.ui.SettingsPage
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JFrame
import javax.swing.SwingUtilities
import kotlinx.serialization.json.*

/** Runs only with --runtime-check, in a new temporary library, using the bundled JVM. */
internal object PackagedRuntimeCheck {
    fun run(output:Path){
        Files.createDirectories(output)
        val google=DesktopGoogleClient.bundled()
        val googleConfigured=google.clientId.isNotBlank()&&google.clientSecret.isNotBlank()
        if(System.getenv("CLOUDREADER_REQUIRE_GOOGLE_DEFAULTS")=="1"){
            check(googleConfigured){"The official build must include its Desktop Google configuration."}
            check(google.clientId==System.getenv("CLOUDREADER_GOOGLE_DESKTOP_CLIENT_ID")){"Bundled Google client does not match the configured build input."}
        }
        // A fingerprint verifies build input propagation without printing the native
        // client's secret. No personal account token or provider request is involved.
        val googleFingerprint=if(googleConfigured)java.security.MessageDigest.getInstance("SHA-256")
            .digest((google.clientId+"\u0000"+google.clientSecret).toByteArray(Charsets.UTF_8))
            .joinToString(""){"%02x".format(it)}else ""
        val appCode=Path.of(DesktopGoogleClient::class.java.protectionDomain.codeSource.location.toURI())
        val appJars=Files.list(if(Files.isRegularFile(appCode))appCode.parent else appCode).use{files->
            files.filter{Files.isRegularFile(it)&&it.fileName.toString().endsWith(".jar")}.sorted().toList()
        }
        check(appJars.isNotEmpty()){"No packaged JARs were available for the distribution inventory."}
        val inventory=appJars.map{file->
            val digest=java.security.MessageDigest.getInstance("SHA-256")
            Files.newInputStream(file).use{input->
                val buffer=ByteArray(65536)
                while(true){val count=input.read(buffer);if(count<0)break;digest.update(buffer,0,count)}
            }
            JsonObject(mapOf("file" to JsonPrimitive(file.fileName.toString()),"size" to JsonPrimitive(Files.size(file)),
                "sha256" to JsonPrimitive(digest.digest().joinToString(""){"%02x".format(it)})))
        }
        Files.writeString(output.resolve("runtime-jars.json"),JsonArray(inventory).toString())
        val root=Files.createTempDirectory("cloudreader-runtime-check")
        var host:ReflowDesktopHost?=null;var frame:JFrame?=null
        try{
            val pdf=root.resolve("page.pdf")
            org.apache.pdfbox.pdmodel.PDDocument().use{doc->
                doc.addPage(org.apache.pdfbox.pdmodel.PDPage());doc.save(pdf.toFile())
            }
            org.apache.pdfbox.Loader.loadPDF(pdf.toFile()).use{doc->
                check(org.apache.pdfbox.rendering.PDFRenderer(doc).renderImage(0).width>0)
            }
            val chapter=root.resolve("chapter.html").toFile().apply{
                writeText("<html><body>"+(1..150).joinToString(""){"<p>Runtime passage $it. Offline books remain on this device.</p>"}+"</body></html>")
            }
            val ready=CountDownLatch(1);val turned=CountDownLatch(1)
            val progress=AtomicReference(0.0)
            SwingUtilities.invokeAndWait{
                val window=JFrame("CloudReader isolated packaged-runtime check")
                host=ReflowDesktopHost(BookRecord(newBookId(),"Runtime check",BookFormat.EPUB,chapter.toPath(),Instant.now()),
                    PreparedPublication(root.toFile(),listOf(PublicationChapter("Chapter",chapter))),{},
                    {value,_->progress.set(value);ready.countDown();if(value>0)turned.countDown()},{})
                frame=window.apply{add(host!!.component);setSize(900,700);isVisible=true}
            }
            check(ready.await(30,TimeUnit.SECONDS)){"Bundled WebKit did not load a local chapter."}
            SwingUtilities.invokeAndWait{host!!.next()}
            check(turned.await(15,TimeUnit.SECONDS)&&progress.get()>0){"Bundled WebKit did not turn a page."}
            SwingUtilities.invokeAndWait{
                val window=frame!!
                val image=java.awt.image.BufferedImage(window.width,window.height,java.awt.image.BufferedImage.TYPE_INT_RGB)
                image.createGraphics().let{graphics->try{window.paint(graphics)}finally{graphics.dispose()}}
                javax.imageio.ImageIO.write(image,"png",output.resolve("packaged-reader.png").toFile())
            }
            // Exercise the actual shared library shell too, including the bundled
            // Compose/Skiko runtime, rather than validating only reader engines.
            val repository=FileLibraryRepository(root.resolve("library")).apply{seedDemo()}
            val names=AtomicReference("")
            SwingUtilities.invokeAndWait{
                host?.close();host=null;frame?.dispose()
                val compose=androidx.compose.ui.awt.ComposePanel().apply{
                    setContent {
                        CloudReaderDesktopApp(repository, SwingFilePicker(), root.resolve("library"))
                    }
                }
                frame=JFrame("CloudReader isolated packaged-library check").apply{add(compose);setSize(1100,800);isVisible=true}
            }
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25)
            while(System.nanoTime()<deadline){
                SwingUtilities.invokeAndWait{
                    names.set(accessibleText(frame!!))
                }
                if(names.get().contains("The Open Shelf")&&names.get().contains("Settings"))break
                Thread.sleep(50)
            }
            check(names.get().contains("The Open Shelf")&&names.get().contains("Settings")){"Bundled shared library UI did not become accessible: ${names.get()}"}
            // GPU-backed Compose panels do not paint into a Java2D image. Only
            // capture the real display on disposable CI desktops, never a user's.
            if(System.getenv("CI")=="true"){
                val bounds=AtomicReference<java.awt.Rectangle>()
                SwingUtilities.invokeAndWait{
                    val window=frame!!
                    val screen=window.graphicsConfiguration.bounds
                    window.setSize(minOf(1100,screen.width-32),minOf(800,screen.height-64))
                    window.setLocation(screen.x+16,screen.y+16);window.toFront()
                    bounds.set(window.bounds)
                }
                val robot=java.awt.Robot();robot.waitForIdle();Thread.sleep(250)
                javax.imageio.ImageIO.write(robot.createScreenCapture(bounds.get()),"png",output.resolve("packaged-library.png").toFile())
            }
            // Only the temporary demo library is connected to the CI client's one-use loopback port.
            val agentChecked = System.getenv("CLOUDREADER_CHECK_MCP_TOKEN")?.let { token ->
                val port = System.getenv("CLOUDREADER_CHECK_MCP_PORT").toInt()
                val readyAgent = java.util.concurrent.CompletableFuture<AgentConnection>()
                lateinit var window: androidx.compose.ui.awt.ComposeWindow
                SwingUtilities.invokeAndWait {
                    frame!!.isVisible = false
                    window = androidx.compose.ui.awt.ComposeWindow().apply {
                        title = "CloudReader isolated agent check"
                        bounds = frame!!.bounds
                        setContent {
                            CloudReaderDesktopApp(repository, SwingFilePicker(), root.resolve("library"),
                                canControl = this@apply::availableForAgentControl,
                                onAgentReady = { readyAgent.complete(it) })
                        }
                        isVisible = true
                        toFront()
                    }
                }
                try {
                    val connection = readyAgent.get(25, TimeUnit.SECONDS)
                    SwingUtilities.invokeAndWait { connection.connect("ws://127.0.0.1:$port/reader", token, true) }
                    val robot = if (System.getenv("CI") == "true") java.awt.Robot() else null
                    val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(40)
                    var forward = false
                    var restored = false
                    var visible = false
                    while (System.nanoTime() < until) {
                        val book = repository.books().single()
                        val edition = desktopBookEdition(book.sourcePath.toFile()).token
                        val anchor = ReadingPlace.decode(book.localLocation, edition, book.progress)
                        val anchored = book.lastOpenedAt != null && anchor != null && anchor.section == 0 && anchor.offset > 0
                        val generation = repository.positionGeneration(book.id)
                        if (robot != null && !forward && generation == 1L && anchored && book.progress in 0.77..0.83) {
                            forward = captureReader(window, robot, output.resolve("packaged-agent-reader-forward.png"))
                        }
                        restored = anchored && generation >= 2L && book.progress in 0.17..0.23
                        if (restored && connection.state.value == AgentState.DISCONNECTED) {
                            visible = robot == null || captureReader(window, robot, output.resolve("packaged-agent-reader.png"))
                            if (visible) break
                        }
                        Thread.sleep(100)
                    }
                    check(restored && connection.state.value == AgentState.DISCONNECTED) {
                        "The packaged reader did not restore the requested demo position."
                    }
                    check(robot == null || forward) { "The requested forward position did not display text." }
                    check(visible) { "The packaged reader did not display text after restoring the demo position." }
                    check(FileLibraryRepository(root.resolve("library")).books().single().progress in 0.17..0.23)
                    true
                } finally {
                    SwingUtilities.invokeAndWait {
                        readyAgent.getNow(null)?.disconnect()
                        window.dispose()
                        frame!!.isVisible = true
                    }
                }
            } ?: false
            verifyReaderControls(root, repository.books().single(), output)
            // Render the real settings screen in both palettes, not a mockup or a color-only test.
            listOf(false,true).forEach{dark->
                SwingUtilities.invokeAndWait{
                    frame!!.contentPane.removeAll()
                    val panel=androidx.compose.ui.awt.ComposePanel().apply{
                        setContent{CloudReaderDesktopApp(repository,SwingFilePicker(),root.resolve("library"),initialDestination=AppDestination.SETTINGS,darkTheme=dark,initialSettingsPage=SettingsPage.STORAGE)}
                    }
                    frame!!.add(panel);frame!!.validate()
                }
                val settingsDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25)
                while(System.nanoTime()<settingsDeadline){
                    SwingUtilities.invokeAndWait{names.set(accessibleText(frame!!))}
                    if(names.get().contains("Connect Google Drive")&&names.get().contains("Advanced Google settings (optional)"))break
                    Thread.sleep(50)
                }
                check(names.get().contains("Connect Google Drive")&&names.get().contains("Advanced Google settings (optional)")){"Bundled settings UI did not become accessible."}
                check(!names.get().contains("Google OAuth client ID (Desktop app)")){"Advanced Google credentials must be hidden by default."}
                if(System.getenv("CI")=="true"){
                    val bounds=AtomicReference<java.awt.Rectangle>()
                    SwingUtilities.invokeAndWait{bounds.set(frame!!.bounds)}
                    val robot=java.awt.Robot();robot.waitForIdle();Thread.sleep(250)
                    javax.imageio.ImageIO.write(robot.createScreenCapture(bounds.get()),"png",output.resolve(if(dark)"packaged-settings-dark.png"else"packaged-settings-light.png").toFile())
                }
            }
            Files.writeString(output.resolve("runtime-check.json"),"""{"pdfRender":true,"webkitLoad":true,"webkitPageTurn":true,"sharedLibraryUI":true,"readingControls":true,"lightSettingsUI":true,"darkSettingsUI":true,"isolatedLibrary":true,"agentControl":$agentChecked,"googleDefaultsConfigured":$googleConfigured,"googleDefaultsSHA256":"$googleFingerprint"}""")
        }finally{
            SwingUtilities.invokeAndWait{host?.close();frame?.dispose()}
            root.toFile().deleteRecursively()
        }
    }

    // Sample the actual display on disposable CI desktops only. The middle of the
    // page must contain ink and paper, independent of the progress bar or window frame.
    private fun captureReader(frame: JFrame, robot: java.awt.Robot, output: Path): Boolean {
        val bounds = AtomicReference<java.awt.Rectangle>()
        SwingUtilities.invokeAndWait { bounds.set(frame.bounds) }
        robot.waitForIdle()
        val image = robot.createScreenCapture(bounds.get())
        var ink = 0
        var paper = 0
        for (y in image.height / 5 until image.height * 4 / 5 step 3) {
            for (x in image.width / 5 until image.width * 4 / 5 step 3) {
                val green = image.getRGB(x, y) ushr 8 and 255
                if (green < 96) ink++
                if (green > 192) paper++
            }
        }
        val visible = ink >= 100 && paper >= 100
        if (visible || !Files.exists(output)) javax.imageio.ImageIO.write(image, "png", output.toFile())
        return visible
    }

    /** Exercise the layered controls in the packaged JVM, including the heavy X11 reader peer. */
    private fun verifyReaderControls(root: Path, book: BookRecord, output: Path) {
        val settings = DesktopSettings(root.resolve("reader-check.properties"))
        val secrets = DesktopSecrets(root, settings)
        val timer = ReadingTimer({ 0L }, { _, _ -> })
        val robot = if (System.getenv("CI") == "true") java.awt.Robot() else null
        lateinit var window: androidx.compose.ui.awt.ComposeWindow
        SwingUtilities.invokeAndWait {
            window = androidx.compose.ui.awt.ComposeWindow().apply {
                title = "CloudReader"
                val screen = graphicsConfiguration.bounds
                setBounds(screen.x + 12, screen.y + 12, minOf(960, screen.width - 24), minOf(770, screen.height - 48))
                setContent {
                    DesktopReader(book, root.resolve("reader-check"), settings, secrets, false, {}, { _, _ -> },
                        { _, _ -> }, timer = timer)
                }
                isVisible = true
                toFront()
            }
        }
        fun accessibleAction(view: javax.accessibility.Accessible, label: String): javax.accessibility.AccessibleAction? {
            val context = view.accessibleContext ?: return null
            if (context.accessibleName == label || label in context.accessibleDescription.orEmpty().split(", ")) {
                context.accessibleAction?.takeIf { it.accessibleActionCount > 0 }?.let { return it }
            }
            return (0 until context.accessibleChildrenCount).firstNotNullOfOrNull { i ->
                context.getAccessibleChild(i)?.let { accessibleAction(it, label) }
            }
        }
        fun expect(label: String, test: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (System.nanoTime() < deadline) {
                var result = false
                SwingUtilities.invokeAndWait { result = test() }
                if (result) return
                Thread.sleep(80)
            }
            error("Packaged reader could not verify $label")
        }
        fun click(label: String) = expect(label) { accessibleAction(window, label)?.doAccessibleAction(0) == true }
        fun capture(name: String) {
            if (robot == null) return
            robot.waitForIdle()
            Thread.sleep(400)
            check(captureReader(window, robot, output.resolve(name))) { "The reading page was obscured in $name" }
        }
        try {
            expect("time and progress") { accessibleText(window).contains("Reading time") }
            click("Show reading controls")
            click("Reading appearance")
            click("Sepia")
            click("Increase text size")
            expect("paper and text size") { settings.readerAppearance().let { it.theme == "Sepia" && it.fontSize == 21 } }
            capture("packaged-appearance.png")
            click("More appearance options")
            expect("additional options") { accessibleText(window).contains("Reset appearance") }
            capture("packaged-appearance-more.png")
            click("Reset appearance")
            click("Done")
            expect("original controls") { accessibleText(window).contains("Hide reading controls") }
            check(settings.readerAppearance().let { it.theme == "System" && it.fontSize == 20 })
        } finally {
            SwingUtilities.invokeAndWait { window.dispose() }
        }
    }

    private fun accessibleText(accessible:javax.accessibility.Accessible):String{
        val context=accessible.accessibleContext?:return ""
        return context.accessibleName.orEmpty()+" "+context.accessibleDescription.orEmpty()+" "+(0 until context.accessibleChildrenCount).joinToString(" "){index->context.getAccessibleChild(index)?.let(::accessibleText).orEmpty()}
    }
}
