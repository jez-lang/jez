package jez

import java.io.FileInputStream
import java.nio.file.{Files, Path}
import java.security.KeyStore
import java.util.Base64
import javax.net.ssl.{KeyManagerFactory, SSLContext, TrustManagerFactory}

import scala.util.Using

import jez.lower.BuildMode

/** Certificates for tests, and programs that use them. The `keytool` of Java makes them. */
trait Certificates extends WorkerChecks:

  private val password = "secret".toCharArray

  /** Has 'NAME.pem' and 'NAME.key' for each server, 'ca.pem' that signs most of them, and all of them in 'all.p12'. */
  protected lazy val folder: Path =
    val folder = Files.createTempDirectory("jez-tls")
    folder.toFile.deleteOnExit()
    val local = List("-ext", "san=dns:localhost,ip:127.0.0.1")
    val signed = List("-signer", "ca")
    val kinds = List(
      "ca" -> List("-dname", "CN=Test", "-ext", "bc:c", "-validity", "30"),
      "good" -> (signed ++ local ++ List("-dname", "CN=localhost", "-validity", "30")),
      "old" -> (signed ++ local ++ List("-dname", "CN=localhost", "-startdate", "-10d", "-validity", "5")),
      "other" -> (signed ++ List("-ext", "san=dns:example.com", "-dname", "CN=localhost", "-validity", "30")),
      "foreign" -> (local ++ List("-dname", "CN=localhost", "-validity", "30"))
    )
    val file = folder.resolve("all.p12")
    val tool = Path.of(sys.props("java.home"), "bin", "keytool").toString
    for (name, options) <- kinds do
      val start = List(tool, "-genkeypair", "-keystore", file.toString, "-storepass", String(password), "-keyalg", "EC", "-groupname", "secp256r1", "-alias", name)
      val process = ProcessBuilder((start ++ options)*).redirectErrorStream(true).start()
      val output = String(process.getInputStream.readAllBytes())
      assertEquals(process.waitFor(), 0, output)
    def write(name: String, kind: String, bytes: Array[Byte]): Unit =
      Files.writeString(folder.resolve(name), s"-----BEGIN $kind-----\n${Base64.getMimeEncoder(64, Array('\n'.toByte)).encodeToString(bytes)}\n-----END $kind-----\n"): Unit
    val store = open(file)
    for (name, _) <- kinds do
      write(s"$name.pem", "CERTIFICATE", store.getCertificate(name).getEncoded)
      write(s"$name.key", "PRIVATE KEY", store.getKey(name, password).getEncoded)
    folder.toFile.listFiles.foreach(_.deleteOnExit())
    folder

  private def open(file: Path): KeyStore =
    val store = KeyStore.getInstance("PKCS12")
    Using.resource(FileInputStream(file.toFile))(store.load(_, password))
    store

  /** Java's TLS, with the certificate 'good' as a server, and trust in 'ca' as a client. */
  protected lazy val peer: SSLContext =
    val all = open(folder.resolve("all.p12"))
    val (own, trusted) = (KeyStore.getInstance("PKCS12"), KeyStore.getInstance("PKCS12"))
    own.load(null, null)
    trusted.load(null, null)
    own.setKeyEntry("good", all.getKey("good", password), password, Array(all.getCertificate("good")))
    trusted.setCertificateEntry("ca", all.getCertificate("ca"))
    val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm)
    keys.init(own, password)
    val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm)
    trust.init(trusted)
    val context = SSLContext.getInstance("TLS")
    context.init(keys.getKeyManagers, trust.getTrustManagers, null)
    context

  protected def certificate(name: String): String = s"""Certificate.read("${Platform.written(folder)}/$name.pem", "${Platform.written(folder)}/$name.key")?"""
  protected def trust: String = s"""Trust.read("${Platform.written(folder)}/ca.pem")?"""

  protected def program(body: String, more: String = ""): String =
    s"""|import jez.http.*
        |import jez.net.*
        |import jez.time.*
        |
        |fn show(r: Result[Response, HttpError]): Unit = r match {
        |  case Ok(a)  => print("$${a.status} $${a.text.getOrElse("?").take(20)}")
        |  case Err(e) => print(e.message)
        |}
        |fn long(size: Int): String = {
        |  mt result = "0123456789"
        |  while (result.size < size) result = "$$result$$result"
        |  result.take(size)
        |}
        |$more
        |fn main(): Result[Unit, Error] = {
        |${body.linesIterator.map("  " + _).mkString("\n")}
        |  Ok(())
        |}
        |""".stripMargin

  protected def check(source: String, output: String*)(using munit.Location): Unit =
    for mode <- BuildMode.values; outcome <- runWith(source, mode, List(1, 4)) do assertEquals(outcome, Outcome(0, output.map(_ + "\n").mkString, ""), mode.toString)

  protected def withServer(name: String, routes: String = "")(body: String): String =
    s"""|vl server = Server(port = 0, certificate = Some(${certificate(name)}))
        |server.get("/hello") { () => "hi" }
        |server.get("/long") { (size: Int) => long(size) }
        |server.post("/same") { r => Response.ofText(r.body.toText.getOrElse("?")) }
        |$routes
        |vl port = server.open()?.port
        |vl running = Future { server.run() }
        |vl trust = $trust
        |vl c = Client("https://localhost:$$port", trust = Some(trust))
        |$body
        |server.stop()
        |running.await()?""".stripMargin
