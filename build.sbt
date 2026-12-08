import Dependencies._

ThisBuild / scalaVersion := "3.9.0"
ThisBuild / version      := "0.1.0-SNAPSHOT"

ThisBuild / scalacOptions := Seq(
  "-encoding",
  "UTF-8",
  "-no-indent",
  "-deprecation",
  "-feature",
  "-unchecked",
  "-java-output-version:17",
  // "-Werror",
  "-Wvalue-discard",
  "-Wnonunit-statement",
  "-Wshadow:all",
  "-Xcheck-macros",
  "-Xmax-inlines:64"
)

Global / onChangedBuildSource := ReloadOnSourceChanges

lazy val root = (project in file("."))
  .settings(
    name                := "scala3-metaprogramming-course",
    libraryDependencies += munit % Test
  )

libraryDependencies += "com.lihaoyi" %% "ujson" % "4.4.3"

// ---------------------------------------------------------------------------
// Metaprogramming tutorial (docs in docs/metaprogramming).
// A macro must be compiled before the code that calls it, so macro definitions
// live in tutorialMacros / tutorialHearth and every call site in tutorialExamples.
// ---------------------------------------------------------------------------

// Lessons 01-07: plain Scala 3 (inline, scala.compiletime, Mirrors, quotes, reflection).
lazy val tutorialMacros = (project in file("tutorial/macros"))
  .settings(
    name := "tutorial-macros"
  )

// Lessons 08-11: the same ideas with Hearth. The Cross Quotes plugin rewrites every
// Type.of / Expr.quote / Expr.splice in this module, so it is kept apart from plain Scala 3 code.
lazy val tutorialHearth = (project in file("tutorial/hearth"))
  .settings(
    name                 := "tutorial-hearth",
    libraryDependencies ++= Seq(
      "com.kubuszok" %% "hearth" % "0.4.6",
      compilerPlugin("com.kubuszok" % "hearth-cross-quotes_3" % "0.4.6")
    )
  )

lazy val tutorialExamples = (project in file("tutorial/examples"))
  .dependsOn(tutorialMacros, tutorialHearth)
  .settings(
    name                := "tutorial-examples",
    libraryDependencies += munit % Test, // lesson 12: testing macros
    scalacOptions       += "-Xmacro-settings:lesson16.log=true" // lesson 16: a switch read by a macro
  )
