# frozen_string_literal: true

require_relative '../lib/1brc'
require_relative '../lib/scala_jvm'

namespace 'scala-jvm' do
  directory ScalaJVM::OUT_DIR

  desc 'Build a self-executable jar'
  build_task = task build: ScalaJVM::OUT_DIR do
    sh 'scala-cli', '--power', 'package', ScalaJVM::MODULE_DIR,
       '--main-class', ScalaJVM::MAIN_CLASS,
       '--assembly', '--preamble=false',
       '--output', ScalaJVM::JAR, '--force'
  end

  desc 'Calculate in Scala JVM'
  task :calculate do
    build_task.invoke unless File.exist?(ScalaJVM::JAR)

    sh 'java', '-jar', ScalaJVM::JAR, OneBRC::MEASUREMENTS_TXT
  end
end
