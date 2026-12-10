package sharry.restserver.oauth

import cats.effect.*
import fs2.Stream

import sharry.backend.auth.AuthConfig
import sharry.common.Ident

import munit.*
import org.http4s.*
import org.http4s.client.Client
import org.http4s.dsl.io.*
import org.http4s.headers.`Content-Type`

class CodeFlowTest extends CatsEffectSuite {

  private val cfg = AuthConfig.OAuth.github("client-id", "client-secret")

  /** A body that fails when it is read a second time, like the body of a response that
    * the ember client did not receive in a single read.
    */
  private def oneShotBody(content: String): IO[EntityBody[IO]] =
    Ref.of[IO, Boolean](false).map { consumed =>
      Stream.eval(consumed.getAndSet(true)).flatMap {
        case true  => Stream.raiseError[IO](new Exception("Body already consumed"))
        case false => Stream.emits(content.getBytes("UTF-8")).covary[IO]
      }
    }

  private def respond(mediaType: MediaType, content: String): IO[Response[IO]] =
    oneShotBody(content).map(body =>
      Response[IO](Status.Ok)
        .withBodyStream(body)
        .withContentType(`Content-Type`(mediaType))
    )

  private def client(tokenType: MediaType, tokenResponse: String): Client[IO] =
    Client.fromHttpApp(HttpApp[IO] {
      case POST -> _ =>
        respond(tokenType, tokenResponse)
      case GET -> _ =>
        respond(MediaType.application.json, """{"login":"jdoe"}""")
      case _ =>
        IO.pure(Response[IO](Status.NotFound))
    })

  private def runFlow(tokenType: MediaType, tokenResponse: String) =
    CodeFlow[IO](client(tokenType, tokenResponse))(cfg, "http://localhost/resume", "code")
      .map(_.id)
      .value

  test("json token response whose body can only be read once") {
    runFlow(
      MediaType.application.json,
      """{"access_token":"abc","token_type":"Bearer","expires_in":300}"""
    ).assertEquals(Some(Ident.unsafe("jdoe")))
  }

  test("form-urlencoded token response whose body can only be read once") {
    runFlow(
      MediaType.application.`x-www-form-urlencoded`,
      "access_token=abc&scope=&token_type=bearer"
    ).assertEquals(Some(Ident.unsafe("jdoe")))
  }

  test("token endpoint answers with an error that is not json") {
    val c = Client.fromHttpApp(HttpApp[IO] { _ =>
      IO.pure(Response[IO](Status.BadRequest).withEntity("invalid_grant"))
    })
    CodeFlow[IO](c)(cfg, "http://localhost/resume", "code").value.assertEquals(None)
  }

  test("parse access token") {
    assertEquals(CodeFlow.parseAccessToken("""{"access_token":"abc"}"""), Some("abc"))
    assertEquals(CodeFlow.parseAccessToken("access_token=abc&scope="), Some("abc"))
    assertEquals(CodeFlow.parseAccessToken("""{"error":"invalid_grant"}"""), None)
    assertEquals(CodeFlow.parseAccessToken(""), None)
  }
}
