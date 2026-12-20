// Run only the trusted upstream amss-format.js. Stub the browser buffer and
// download APIs so the real codec can be exercised without a WebView.
import { readFileSync, writeFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'
import assert from 'node:assert/strict'
const [, , modulePath, input, output] = process.argv
let blob
const PKAudioEditor = {_deps:{}}
const window = { URL: { createObjectURL(value) { blob = value; return 'blob:fixture' }, revokeObjectURL(){} } }
const document = { createElement(){return { style:{}, click(){} }}, body:{appendChild(){},removeChild(){}} }
runInNewContext(readFileSync(modulePath,'utf8'),{
    window, document, PKAudioEditor, TextEncoder, TextDecoder, Blob, setTimeout(callback){callback()}
})
const ac = {
    createBuffer(numberOfChannels,length,sampleRate) {
        const data=Array.from({length:numberOfChannels},()=>new Float32Array(length))
        return {numberOfChannels,length,sampleRate,getChannelData(i){return data[i]}}
    }
}
const fmt=new PKAudioEditor._deps.amss({engine:{wavesurfer:{backend:{ac}}}})
const raw=readFileSync(input)
const project=fmt.DecodeMultitrack(raw.buffer.slice(raw.byteOffset,raw.byteOffset+raw.byteLength))
assert.ok(project)
assert.equal(project.clips.length,3)
assert.equal(project.tracks[0].name,'人声')
assert.equal(project.tracks[1].rec,true)
assert.equal(project.selected_clip,'mc2')
assert.equal(project.beat_sig,'6/8')
assert.equal(project.beat_bpm,123)
assert.equal(project.master_vol,.75)
assert.equal(project.markers[0].name,'第一拍')
assert.equal(project.xfades['mc1:mc2'],1)
assert.equal(project.clips[0].buffer,project.clips[2].buffer)
assert.notEqual(project.clips[0].buffer,project.clips[1].buffer)
assert.equal(project.clips[1].buffer.getChannelData(0)[100],.125)
assert.equal(project.clips[1].buffer.getChannelData(1)[100],-.25)
project.clips[1].name='网页改名'
project.tracks[0].vol=.25
project.beat_bpm=87
const extra=ac.createBuffer(1,44100,44100)
extra.getChannelData(0).fill(.5)
project.clips.push({track:'mt2',id:'mc4',buffer:extra,name:'mono',in:0,out:1,start:1})
assert.equal(fmt.ExportMultitrack('session',project),true)
writeFileSync(output,new Uint8Array(await blob.arrayBuffer()))
console.log('Android -> AudioMass decoder OK, exported 44.1 kHz mono + stereo project')
