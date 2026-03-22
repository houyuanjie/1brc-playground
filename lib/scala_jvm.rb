# frozen_string_literal: true

module ScalaJVM
  MODULE_DIR = File.expand_path('../scala-jvm', __dir__)
  BUILD_DIR = File.join(MODULE_DIR, '.scala-build')
  OUT_DIR = File.join(MODULE_DIR, 'out')
  JAR = File.join(OUT_DIR, '1brc-scala-jvm.jar')
  MAIN_CLASS = 'ffm_and_future_impl.main'
end
