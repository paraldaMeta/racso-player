import {packager} from '@electron/packager'
import {execFileSync} from 'node:child_process'
import {readFileSync} from 'node:fs'
const pkg = JSON.parse(readFileSync('package.json','utf8'))
const [out] = await packager({
  name: pkg.productName, dir: '.', out: 'dist', platform: 'darwin', arch: 'arm64',
  electronVersion: pkg.devDependencies.electron, appBundleId: 'studio.racso.htmlplayer',
  overwrite: true, extraResource: ['examples/pearl'], asar: true, osxSign: false,
  icon: 'Player.icns', ignore: /^\/(?:(?:dist|tests|examples|outputs|\.git)(?:\/|$)|android\/(?!assets(?:\/|$)))/,
  extendInfo: {
    CFBundleDisplayName: pkg.productName, NSHighResolutionCapable: true,
    CFBundleDocumentTypes: [{
      CFBundleTypeName: 'HTML', CFBundleTypeRole: 'Viewer', LSHandlerRank: 'Alternate',
      LSItemContentTypes: ['public.html'], CFBundleTypeExtensions: ['html','htm']
    }]
  }
})
const bundle = out + '/Racso Player.app'
execFileSync('codesign',['--force','--deep','--sign','-',bundle])
execFileSync('codesign',['--verify','--deep','--strict',bundle])
console.log(bundle)
