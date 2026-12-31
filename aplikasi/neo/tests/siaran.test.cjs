const {test}=require('node:test');
const assert=require('node:assert/strict');
const {siaranPresentation:lihat}=require('../src/main/assets/app.js');
test('Siaran mati tidak menampilkan lencana atau kode',()=>{
 for(const s of [undefined,{fase:'MATI',diatur:true},{fase:'GAGAL',pesan:'x',pin:'123456'}]){
  const v=lihat(s);assert.equal(v.badge,'');assert.equal(v.kode,false);assert.equal(v.tombol,'Mulai siaran');
 }
 assert.match(lihat({fase:'MATI',diatur:false}).pesan,/Atur server/);
});
test('Lencana siaran memuat durasi dan jumlah penonton',()=>{
 const v=lihat({fase:'TAYANG',detik:125,penonton:2,pin:'123456'});
 assert.equal(v.badge,'SIARAN 02:05 · 2 menonton');assert.equal(v.kode,true);assert.equal(v.tombol,'Hentikan siaran');
});
test('Saat sinyal hilang pilot tahu siarannya terputus, dan persiapan bisa dibatalkan',()=>{
 assert.match(lihat({fase:'MENYAMBUNG',pin:'123456'}).badge,/TERPUTUS/);
 const v=lihat({fase:'MENYIAPKAN'});assert.equal(v.tombol,'Batalkan');assert.equal(v.badge,'');
});
test('Tombol suara mengikuti keadaannya, dan Suruh tidak ada di mode RC-N3',()=>{
 const {suaraPresentation:suara}=require('../src/main/assets/app.js');
 assert.deepEqual([suara(undefined,'demo').suruh,suara(undefined,'demo').tanya],['Suruh','Tanya']);
 const v=suara({suruh:'MENDENGAR',tanya:'DIAM',teks:'▶ maju 1.0 m',kopilot:true,mesin:'SIAP',online:true},'neo');
 assert.equal(v.suruh,'Tutup');assert.ok(v.suruhAktif);assert.equal(v.teks,'▶ maju 1.0 m');assert.equal(v.pasang,false);assert.match(v.status,/Gemini/);
 assert.equal(suara({},'o4').suruhAda,false);assert.equal(suara({},'neo').suruhAda,true);
 assert.deepEqual(['MENDENGAR','BERPIKIR'].map(t=>suara({tanya:t},'neo').tanya),['Kirim','Batal']);
 assert.equal(suara({mesin:'BELUM_ADA_SUARA'},'neo').pasang,true);assert.equal(suara({mesin:'BELUM_ADA_SUARA',kopilot:false},'neo').pasang,false);
});
test('RTH dan Ikuti hanya muncul saat drone terbang sendiri, dan tidak di mode RC-N3',()=>{
 const {gerakPresentation:gerak}=require('../src/main/assets/app.js');
 assert.equal(gerak(undefined,'demo').ada,false);assert.equal(gerak({udara:false},'neo').ada,false);assert.equal(gerak({udara:true,teks:'x'},'o4').ada,false);assert.equal(gerak({udara:true,teks:'x'},'o4').teks,'');
 const v=gerak({udara:true,rth:true,teks:'RTH · 3.2 m ke H',jarakH:3.2,naik:200,jarakIkuti:5},'neo');
 assert.deepEqual([v.ada,v.rth,v.rthAktif,v.ikuti,v.teks,v.jauh,v.naik,v.jarak],[true,'Batal RTH',true,'Ikuti','RTH · 3.2 m ke H','H 3,2 m',200,5]);
 assert.equal(gerak({udara:true,ikuti:true},'demo').ikuti,'Berhenti ikuti');
 assert.equal(gerak({udara:true,orang:[1,2]},'neo').orang,null);assert.deepEqual(gerak({udara:true,orang:[1,2],arah:30},'demo').orang,[1,2]);
});
