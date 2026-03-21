# frozen_string_literal: true

require_relative '../lib/1brc'

namespace '1brc' do
  desc 'Build 1brc average.jar'
  build_task = task :build do
    sh 'mvn', '--file', OneBRC::POM, 'package'
  end

  desc 'Run create_measurements.sh'
  task :create_measurements_txt, [:size] do |_t, args|
    build_task.invoke unless File.exist?(OneBRC::JAR)

    sh OneBRC::CREATE_MEASUREMENTS_SH, args.size, { chdir: OneBRC::MODULE_DIR }
  end
end
