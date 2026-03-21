# frozen_string_literal: true

module OneBRC
  MODULE_DIR = File.expand_path('../1brc', __dir__)
  POM = File.join(MODULE_DIR, 'pom.xml')
  JAR = File.join(MODULE_DIR, 'target', 'average-1.0.0-SNAPSHOT.jar')
  CREATE_MEASUREMENTS_SH = File.join(MODULE_DIR, 'create_measurements.sh')
  MEASUREMENTS_TXT = File.join(MODULE_DIR, 'measurements.txt')
end
