# frozen_string_literal: true

require_relative '../lib/1brc'
require_relative '../lib/javascript_bun'

namespace 'javascript-bun' do
  desc 'Calculate in Javascript Bun'
  task :calculate do
    sh 'bun', 'run', JavascriptBun::INDEX_JS, '--', OneBRC::MEASUREMENTS_TXT
  end
end
