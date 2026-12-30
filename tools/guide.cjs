// Offline standalone quick start. Embed only screenshots from isolated test devices.
const fs=require('node:fs'),path=require('node:path');
const root=path.resolve(__dirname,'..');
const shots=[
    ['tab120','微信占用大，先从这里看','打开「清理 → 微信空间」。允许查看使用情况后，先看微信的缓存和用户数据分别有多大。图里是独立测试机，未安装微信，也可以检查以前导出的公共文件。'],
    ['appdelta','回来看实际减少了多少','通过「去微信管理缓存」进入微信。搜索「存储空间」，只处理明确的临时缓存。用返回键回到分析页面。图中用样本应用演示了清理前后对比，缓存减少 5.04 MB，用户数据未变。'],
    ['wxoverview','检查公开保存的文件','在微信空间点「查找重复文件」。可对比公开下载、相册与文档。系统标注和目录推测会分别显示。数字仅代表可读的公开内容，不能直接和微信用量相加。'],
    ['wxcompare','哪些文件可以手选','确认上下两条路径。示例中只有下载根目录里的编号副本允许手选，默认不勾选。微信导出目录和相册保留原样。其他软件可能依赖原路径，拿不准就跳过。'],
    ['wxStage','批量暂存，可撤销','本例只把手选的 1 MB 下载副本移入回收站。打开保留件检查内容后，再决定「释放本次空间」或「撤销本次清理」。暂存期间不会增加可用空间。'],
    ['clean','扫描后先看可处理项','从首页点「扫描文件」。确认后按需允许管理共享文件。扫描本身不会删文件。绿色按钮只暂存通过核对的项目。没有合适项目时，不会自动扩大范围。'],
    ['preview','先看保留哪一份','点「查看」检查待移入和将保留的路径。取消勾选只对本次扫描生效。想以后也跳过，请点「保护」并选择文件或所在目录。'],
    ['batch','只处理这一次','示例里取消勾选了第 2 个文件。移入回收站后可以「撤销本次清理」。核对无误再选「释放本次空间」并确认，彻底删除后无法撤销。不会清空历史回收项。'],
    ['cache','外部缓存单独清理','「一键清理外部缓存」会请求系统确认，不经过回收站。图中系统清掉了专门放入的 16 MB 测试缓存。可用空间的变化也会受其他应用影响。'],
    ['home','先找占用大户','点「开启应用监控」，在系统里允许查看使用情况。返回后打开「应用」，按占用大小排序。第二次记录后可以看增长。'],
    ['detail','分清增长来自哪里','样本增加 24 MB，其中 10 MB 是缓存。用户数据增长较多时，先去应用内检查下载和离线内容。系统里的「清除数据」会影响账号及本地资料。'],
    ['settings','检查后台有没有运行','在设置里选记录频率，按需开启空间提醒。「上次定时记录」显示定时任务成功写入的时间。手动刷新不会更新这个时间。'],
    ['folders','找到大文件的位置','在清理页点「公共目录占用」。这里只统计扫描可见的目录。想保留的照片、视频和文档不要在别处手动删除。'],
    ['residue','先核实卸载残留','没有卸载记录时会标注「疑似」。之前卸载的软件不一定有记录。不认识的文件建议先保留。点「保护」可以跳过文件或所在目录。'],
    ['duplicates','保留至少一份','核对「待移入」和「将保留」两条路径。移入回收站后仍占空间，核对无误后再彻底删除。若保留副本被移走，工具会跳过删除。'],
    ['packing','只压缩适合的闲置文件','查看预计收益。确认后以经校验的 ZIP 替换原件，不经过回收站。需要时从这里还原。游戏私有资源和运行中的缓存无法直接压缩。'],
    ['interrupted','处理意外中断','如果压缩时应用被关闭，先重新扫描。核对源文件仍在，再清理未完成的临时副本。请勿直接删除名称相似的隐藏文件。']
];
const cards=shots.map(([id,title,desc],i)=>{
    const b=fs.readFileSync(path.join(root,'docs','screens',id+'.png'));
    if(b.readUInt32BE(0)!==0x89504e47)throw Error(id);
    return '<article><h2><i>'+String(i+1).padStart(2,'0')+'</i>'+title+'</h2><p>'+desc+'</p><img alt="'+title+'的模拟器实测界面" loading="lazy" width="1240" height="2772" src="data:image/png;base64,'+b.toString('base64')+'"></article>';
}).join('');
const html='<!doctype html><html lang="zh-Hans"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src \'none\'; style-src \'unsafe-inline\'; img-src data:"><title>存储优化 · OPPO 使用指南</title><style>'+
'body{background:#f3f6f5;color:#163434;font:16px/1.75 system-ui,"Microsoft Yahei",sans-serif;margin:0}main{max-width:1120px;margin:auto;padding:clamp(15px,3vw,42px)}header,aside,article{padding:clamp(18px,2.2vw,30px);border-radius:23px;background:white}header{background:linear-gradient(120deg,#123f41,#126459);color:white}small{color:#b8f2cf;font-size:14px;letter-spacing:1px}h1,h2,p{margin:0}h1{line-height:1.25;font-size:clamp(26px,5vw,40px);margin:10px 0 14px}h2{font-size:20px;line-height:1.45}p{margin-top:10px}article p{color:#405a5c;font-size:15px}section{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(305px,100%),1fr));gap:18px;margin:18px 0}article{display:flex;flex-direction:column;gap:5px}img{display:block;box-sizing:border-box;width:100%;height:auto;border-radius:18px;border:1px solid #dde6e3;margin-top:auto;align-self:center}i{font-style:normal;font-size:13px;color:#087869;background:#dcf5ee;display:inline-block;border-radius:20px;padding:4px 9px;margin-right:9px}article p{padding-bottom:15px}aside{margin-top:18px}b{color:#087869}header p{max-width:840px}footer{font-size:13px;color:#586c72;margin:18px auto;text-align:center}summary{cursor:pointer;font-weight:650}details{padding:12px 0}details+details{border-top:1px solid #edf0f1}@media print{section{grid-template-columns:1fr 1fr}article{break-inside:avoid}img{width:70%}}'+
'</style><main><header><small>OPPO · COLOROS 16　/　1.2.0</small><h1>存储优化使用指南</h1><p>把 APK 传到手机，在文件管理中确认来源后安装。仅相同签名的旧版可直接覆盖更新。建议先看应用排行，再检查下载目录及重复副本。</p></header>'+
'<aside><b>保护聊天记录和原画质</b><p>在微信搜索「存储空间」，也可从「我 → 设置 → 通用 → 存储空间 → 缓存」进入。不要全选。清理原图或原视频可能只剩普通画质。不要选聊天记录，不点系统的「清除数据」。重要文件先另行备份。</p><p>只看用量时允许「查看使用情况」即可。检查共享文件才需要「所有文件访问权限」。工具不读取微信的私有聊天数据库，无联网权限。</p><p>齿轮设置里可开启「空间提醒」。默认每小时尝试记录一次，最短 15 分钟。省电策略可能延后任务。</p><p>以下为安卓模拟器实测。前五图为 1.2.0，其他功能沿用先前版本示例。系统未安装真实微信，目录、文件、容量和应用数据均为测试样本。</p></aside>'+
'<section>'+cards+'</section><aside><h2>常见问题</h2><details open><summary>为什么显示没有适合一键清理的文件？</summary><p>文件一键清理只纳入下载目录里与原件完整一致的旧编号安装包、已记录卸载且有缓存日志证明中断的旧临时文件。收藏、疑似残留、单独的旧安装包、聊天附件、相册、文档和其他大文件都不会自动选中。厂商本地收藏可能未同步，重要目录请手动加保护。</p></details><details><summary>游戏和聊天软件如何处理？</summary><p>游戏优先检查语音、地图、可选资源包。若系统报告支持归档，应用详情会提示去系统应用信息页操作，恢复依赖原安装商店。先核对账号和存档。聊天软件优先在应用内清理不需要的附件，避免清空数据。</p></details>'+
'<details><summary>后台不更新怎么办？</summary><p>确认未选择「仅手动」，并检查应用用量权限。若长时间不更新，可在 ColorOS 设置里搜索「应用耗电管理」或「允许后台活动」。菜单以本机为准。强制停止后要重新启动应用。</p></details>'+
'<details><summary>重装后回收站还能找回吗？</summary><p>卸载前先恢复要保留的文件。如果已经重装，在重新授权并扫描后查看「可能的旧回收文件」。该入口只允许找回，无法保证覆盖所有情况。也可在原目录显示隐藏文件，查找以 .storage-keeper- 开头的文件夹。</p></details>'+
'<details><summary>压缩前需要多少空间？</summary><p>需要容纳新副本，另外预留至少 512 MB。需要还原时要能容纳完整原件。处理单个文件期间保持应用打开。重要数据先备份。已压缩的文件通常不值得再次压缩。</p></details></aside><footer>存储优化　·　本机处理　·　无需 Root　·　个人测试版</footer></main></html>';
fs.mkdirSync(path.join(root,'dist'),{recursive:true});
fs.writeFileSync(path.join(root,'dist','存储优化-OPPO图文指南.html'),html);
console.log('Embedded',cards.match(/<img /g).length,'screenshots');
