// KnowOpsAgent 前端应用
class KnowOpsAgentApp {
    constructor() {
        this.apiBaseUrl = 'http://localhost:9900/api';
        this.currentMode = 'quick'; // 'quick' 或 'stream'
        this.currentUserId = localStorage.getItem('chatUserId') || 'user_001';
        this.sessionId = null;
        this.isStreaming = false;
        this.currentChatHistory = []; // 当前对话的消息历史
        this.chatHistories = []; // 服务端历史对话
        this.isCurrentChatFromHistory = false; // 标记当前对话是否是从历史记录加载的
        
        this.initializeElements();
        this.bindEvents();
        this.updateUI();
        this.initMarkdown();
        this.checkAndSetCentered();
        this.renderChatHistory();
        this.loadChatHistories();
    }

    // 初始化Markdown配置
    initMarkdown() {
        // 等待 marked 库加载完成
        const checkMarked = () => {
            if (typeof marked !== 'undefined') {
                try {
                    // 配置marked选项
                    marked.setOptions({
                        breaks: true,  // 支持GFM换行
                        gfm: true,     // 启用GitHub风格的Markdown
                        headerIds: false,
                        mangle: false
                    });

                    // 配置代码高亮
                    if (typeof hljs !== 'undefined') {
                        marked.setOptions({
                            highlight: function(code, lang) {
                                if (lang && hljs.getLanguage(lang)) {
                                    try {
                                        return hljs.highlight(code, { language: lang }).value;
                                    } catch (err) {
                                        console.error('代码高亮失败:', err);
                                    }
                                }
                                return code;
                            }
                        });
                    }
                    console.log('Markdown 渲染库初始化成功');
                } catch (e) {
                    console.error('Markdown 配置失败:', e);
                }
            } else {
                // 如果 marked 还没加载，等待一段时间后重试
                setTimeout(checkMarked, 100);
            }
        };
        checkMarked();
    }

    // 安全地渲染 Markdown
    renderMarkdown(content) {
        if (!content) return '';
        
        // 检查 marked 是否可用
        if (typeof marked === 'undefined') {
            console.warn('marked 库未加载，使用纯文本显示');
            return this.escapeHtml(content);
        }
        
        try {
            const html = marked.parse(content);
            return html;
        } catch (e) {
            console.error('Markdown 渲染失败:', e);
            return this.escapeHtml(content);
        }
    }

    // 高亮代码块
    highlightCodeBlocks(container) {
        if (typeof hljs !== 'undefined' && container) {
            try {
                container.querySelectorAll('pre code').forEach((block) => {
                    if (!block.classList.contains('hljs')) {
                        hljs.highlightElement(block);
                    }
                });
            } catch (e) {
                console.error('代码高亮失败:', e);
            }
        }
    }

    decorateAcademicSearchResults(container) {
        if (!container) return;
        const orderedItems = container.querySelectorAll('ol > li');
        orderedItems.forEach((item, index) => {
            if (item.querySelector('.academic-read-btn')) return;
            if (!this.looksLikeAcademicPaperItem(item)) return;

            const button = document.createElement('button');
            button.className = 'academic-read-btn';
            button.type = 'button';
            button.textContent = '精读';
            button.title = `精读第 ${index + 1} 篇`;
            button.addEventListener('click', () => this.readAcademicPaper(index + 1));
            item.appendChild(button);
        });
    }

    looksLikeAcademicPaperItem(item) {
        const text = (item.textContent || '').toLowerCase();
        if (text.includes('arxiv') || text.includes('openalex') || text.includes('doi')) {
            return true;
        }
        return Array.from(item.querySelectorAll('a')).some(link => {
            const href = (link.getAttribute('href') || '').toLowerCase();
            return href.includes('arxiv.org') || href.includes('openalex.org') || href.includes('doi.org');
        });
    }

    async readAcademicPaper(index) {
        if (!this.sessionId) {
            this.showNotification('请先完成一次论文搜索，再选择精读。', 'error');
            return;
        }
        const loadingMessage = this.addLoadingMessage(`正在精读第 ${index} 篇...`);
        try {
            const response = await fetch(`${this.apiBaseUrl}/academic/papers/read`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ conversationId: this.sessionId, index })
            });
            const payload = await response.json();
            if (payload.code !== 200) {
                throw new Error(payload.message || '精读失败');
            }
            const markdown = this.renderAcademicReadingResult(payload.data || {});
            this.updateLoadingMessage(loadingMessage, markdown, []);
        } catch (error) {
            this.updateLoadingMessage(loadingMessage, '精读失败：' + error.message, []);
        }
    }

    renderAcademicReadingResult(result) {
        const stages = (result.stageMessages || []).map(stage => `- ${stage}`).join('\n');
        if (result.status === 'READY') {
            return `### 论文精读已完成\n\n${stages}\n\n#### 阅读卡片素材\n\n${result.evidenceMarkdown || ''}`;
        }
        if (result.status === 'ABSTRACT_ONLY') {
            return `### 暂不能全文精读\n\n${stages}\n\n${result.downgradeNote || ''}`;
        }
        return `### 精读失败，可重试\n\n${stages}\n\n${result.errorMessage || ''}\n\n${result.downgradeNote || ''}`;
    }

    // 初始化DOM元素
    initializeElements() {
        // 侧边栏元素
        this.sidebar = document.querySelector('.sidebar');
        this.newChatBtn = document.getElementById('newChatBtn');
        this.aiOpsSidebarBtn = document.getElementById('aiOpsSidebarBtn');
        this.globalUploadBtn = document.getElementById('globalUploadBtn');
        this.globalFileInput = document.getElementById('globalFileInput');

        // 输入区域元素
        this.messageInput = document.getElementById('messageInput');
        this.sendButton = document.getElementById('sendButton');
        this.toolsBtn = document.getElementById('toolsBtn');
        this.toolsMenu = document.getElementById('toolsMenu');
        this.uploadFileItem = document.getElementById('uploadFileItem');
        this.modeSelectorBtn = document.getElementById('modeSelectorBtn');
        this.modeDropdown = document.getElementById('modeDropdown');
        this.currentModeText = document.getElementById('currentModeText');
        this.fileInput = document.getElementById('fileInput');
        
        // 聊天区域元素
        this.chatMessages = document.getElementById('chatMessages');
        this.loadingOverlay = document.getElementById('loadingOverlay');
        this.chatContainer = document.querySelector('.chat-container');
        this.welcomeGreeting = document.getElementById('welcomeGreeting');
        this.chatHistoryList = document.getElementById('chatHistoryList');
        this.userIdInput = document.getElementById('userIdInput');
        if (this.userIdInput) {
            this.userIdInput.value = this.currentUserId;
        }
        
        // 初始化时检查是否需要居中
        this.checkAndSetCentered();

        // 论文推送弹窗元素
        this.researchFeedSidebarBtn = document.getElementById('researchFeedSidebarBtn');
        this.researchFeedModal = document.getElementById('researchFeedModal');
        this.researchFeedBackdrop = document.getElementById('researchFeedBackdrop');
        this.researchFeedCloseBtn = document.getElementById('researchFeedCloseBtn');
        this.researchFeedFetchBtn = document.getElementById('researchFeedFetchBtn');
        this.researchFeedMoreBtn = document.getElementById('researchFeedMoreBtn');
        this.researchFeedImportBtn = document.getElementById('researchFeedImportBtn');
        this.researchFeedHint = document.getElementById('researchFeedHint');
        this.researchFeedList = document.getElementById('researchFeedList');
        this.researchFeedConvPicker = document.getElementById('researchFeedConvPicker');
        this.researchFeedConvSelect = document.getElementById('researchFeedConvSelect');
        this.researchFeedConfirmImport = document.getElementById('researchFeedConfirmImport');
        this.researchFeedCancelImport = document.getElementById('researchFeedCancelImport');
        this.researchFeedSessionId = null;
        this.researchFeedSelectedItems = [];
        this.researchFeedSelectedUrls = new Set();
        this.researchFeedAllItems = [];
        this.researchFeedFilterSource = 'all';
        this.researchFeedLoadToken = 0;
    }

    // 绑定事件监听器
    bindEvents() {
        // 新建对话
        if (this.newChatBtn) {
            this.newChatBtn.addEventListener('click', () => this.newChat());
        }

        if (this.userIdInput) {
            this.userIdInput.addEventListener('change', () => this.changeUserId());
            this.userIdInput.addEventListener('keydown', (e) => {
                if (e.key === 'Enter') {
                    e.preventDefault();
                    this.changeUserId();
                }
            });
        }
        
        // AI Ops按钮
        if (this.aiOpsSidebarBtn) {
            this.aiOpsSidebarBtn.addEventListener('click', () => this.triggerAIOps());
        }

        // 论文推送按钮
        if (this.researchFeedSidebarBtn) {
            this.researchFeedSidebarBtn.addEventListener('click', () => this.openResearchFeedModal());
        }
        if (this.researchFeedCloseBtn) {
            this.researchFeedCloseBtn.addEventListener('click', () => this.closeResearchFeedModal());
        }
        if (this.researchFeedBackdrop) {
            this.researchFeedBackdrop.addEventListener('click', () => this.closeResearchFeedModal());
        }
        if (this.researchFeedFetchBtn) {
            this.researchFeedFetchBtn.addEventListener('click', () => this.fetchResearchFeedStart());
        }
        if (this.researchFeedMoreBtn) {
            this.researchFeedMoreBtn.addEventListener('click', () => this.fetchResearchFeedMore());
        }
        if (this.researchFeedImportBtn) {
            this.researchFeedImportBtn.addEventListener('click', () => this.showConvPicker());
        }
        if (this.researchFeedConfirmImport) {
            this.researchFeedConfirmImport.addEventListener('click', () => this.confirmImport());
        }
        if (this.researchFeedCancelImport) {
            this.researchFeedCancelImport.addEventListener('click', () => this.hideConvPicker());
        }
        if (this.researchFeedList) {
            this.researchFeedList.addEventListener('change', (e) => this.handleCheckboxChange(e));
        }
        // 论文推送来源筛选
        const filterContainer = document.getElementById('researchFeedFilter');
        if (filterContainer) {
            filterContainer.addEventListener('click', (e) => {
                const btn = e.target.closest('.research-feed-filter-btn');
                if (!btn) return;
                filterContainer.querySelectorAll('.research-feed-filter-btn').forEach(b => b.classList.remove('active'));
                btn.classList.add('active');
                this.researchFeedFilterSource = btn.dataset.source || 'all';
                this.applyResearchFeedFilter();
            });
        }
        
        // 模式选择下拉菜单
        if (this.modeSelectorBtn) {
            this.modeSelectorBtn.addEventListener('click', (e) => {
                e.stopPropagation();
                this.toggleModeDropdown();
            });
        }
        
        // 下拉菜单项点击
        const dropdownItems = document.querySelectorAll('.dropdown-item');
        dropdownItems.forEach(item => {
            item.addEventListener('click', (e) => {
                const mode = item.getAttribute('data-mode');
                this.selectMode(mode);
                this.closeModeDropdown();
            });
        });
        
        // 点击外部关闭下拉菜单
        document.addEventListener('click', (e) => {
            if (!this.modeSelectorBtn.contains(e.target) && 
                !this.modeDropdown.contains(e.target)) {
                this.closeModeDropdown();
            }
        });
        
        // 发送消息
        if (this.sendButton) {
            this.sendButton.addEventListener('click', () => this.sendMessage());
        }
        
        if (this.messageInput) {
            this.messageInput.addEventListener('keypress', (e) => {
                if (e.key === 'Enter' && !e.shiftKey) {
                    e.preventDefault();
                    this.sendMessage();
                }
            });
        }
        
        // 工具按钮和菜单
        if (this.toolsBtn) {
            this.toolsBtn.addEventListener('click', (e) => {
                e.stopPropagation();
                this.toggleToolsMenu();
            });
        }
        
        // 工具菜单项点击事件
        if (this.uploadFileItem) {
            this.uploadFileItem.addEventListener('click', () => {
                if (this.fileInput) {
                    this.fileInput.click();
                }
                this.closeToolsMenu();
            });
        }
        
        // 点击外部关闭工具菜单
        document.addEventListener('click', (e) => {
            if (this.toolsBtn && this.toolsMenu && 
                !this.toolsBtn.contains(e.target) && 
                !this.toolsMenu.contains(e.target)) {
                this.closeToolsMenu();
            }
        });
        
        if (this.fileInput) {
            this.fileInput.addEventListener('change', (e) => this.handleFileSelect(e));
        }

        // 全局知识库上传
        if (this.globalUploadBtn) {
            this.globalUploadBtn.addEventListener('click', () => {
                if (this.globalFileInput) {
                    this.globalFileInput.click();
                }
            });
        }
        if (this.globalFileInput) {
            this.globalFileInput.addEventListener('change', (e) => this.handleGlobalFileSelect(e));
        }
    }

    // 切换工具菜单显示/隐藏
    toggleToolsMenu() {
        if (this.toolsMenu && this.toolsBtn) {
            const wrapper = this.toolsBtn.closest('.tools-btn-wrapper');
            if (wrapper) {
                wrapper.classList.toggle('active');
            }
        }
    }

    // 关闭工具菜单
    closeToolsMenu() {
        if (this.toolsMenu && this.toolsBtn) {
            const wrapper = this.toolsBtn.closest('.tools-btn-wrapper');
            if (wrapper) {
                wrapper.classList.remove('active');
            }
        }
    }

    // 新建对话
    newChat() {
        if (this.isStreaming) {
            this.showNotification('请等待当前对话完成后再新建对话', 'warning');
            return;
        }

        // 停止所有进行中的操作
        this.isStreaming = false;
        
        // 清空输入框
        if (this.messageInput) {
            this.messageInput.value = '';
        }
        
        // 清空当前对话历史
        this.currentChatHistory = [];
        
        // 重置标记
        this.isCurrentChatFromHistory = false;
        
        // 清空聊天记录
        if (this.chatMessages) {
            this.chatMessages.innerHTML = '';
        }
        
        // 新对话由后端在首条消息时创建 conversationId
        this.sessionId = null;
        
        // 重置模式为快速
        this.currentMode = 'quick';
        this.updateUI();
        
        // 重新设置居中样式（确保对话框居中显示）
        this.checkAndSetCentered();
        
        // 确保容器有过渡动画
        if (this.chatContainer) {
            this.chatContainer.style.transition = 'all 0.5s ease';
        }
        
        // 更新历史对话列表
        this.renderChatHistory();
    }

    changeUserId() {
        const nextUserId = (this.userIdInput?.value || '').trim() || 'user_001';
        if (nextUserId === this.currentUserId) {
            return;
        }
        this.currentUserId = nextUserId;
        localStorage.setItem('chatUserId', this.currentUserId);
        this.sessionId = null;
        this.currentChatHistory = [];
        this.isCurrentChatFromHistory = false;
        if (this.chatMessages) {
            this.chatMessages.innerHTML = '';
        }
        this.checkAndSetCentered();
        this.loadChatHistories();
    }
    
    // 保存当前对话到历史记录（新建）
    saveCurrentChat() {
        // 历史由后端数据库保存，这里保留方法兼容旧调用点。
    }
    
    // 更新当前对话的历史记录
    updateCurrentChatHistory() {
        // 历史由后端数据库保存，这里保留方法兼容旧调用点。
    }
    
    // 加载历史对话列表
    async loadChatHistories() {
        try {
            const response = await fetch(`${this.apiBaseUrl}/chat/list?userId=${encodeURIComponent(this.currentUserId)}`);
            if (!response.ok) {
                throw new Error(`HTTP错误: ${response.status}`);
            }
            const payload = await response.json();
            this.chatHistories = (payload.data || []).map(conversation => ({
                id: conversation.conversationId,
                title: conversation.title || '新对话',
                updatedAt: conversation.updatedAt
            }));
            this.renderChatHistory();
        } catch (e) {
            console.error('加载历史对话失败:', e);
            this.chatHistories = [];
            this.renderChatHistory();
        }
    }
    
    // 保存历史对话列表到localStorage
    saveChatHistories() {
        // 历史由后端数据库保存，这里保留方法兼容旧调用点。
    }
    
    // 渲染历史对话列表
    renderChatHistory() {
        if (!this.chatHistoryList) {
            return;
        }
        
        this.chatHistoryList.innerHTML = '';
        
        if (this.chatHistories.length === 0) {
            return;
        }
        
        this.chatHistories.forEach((history, index) => {
            const historyItem = document.createElement('div');
            historyItem.className = 'history-item';
            historyItem.dataset.historyId = history.id;
            
            historyItem.innerHTML = `
                <div class="history-item-content">
                    <span class="history-item-title">${this.escapeHtml(history.title)}</span>
                </div>
                <button class="history-item-delete" data-history-id="${history.id}" title="删除">
                    <svg viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
                        <path d="M18 6L6 18M6 6L18 18" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
                    </svg>
                </button>
            `;
            
            // 点击历史项加载对话
            historyItem.addEventListener('click', (e) => {
                if (!e.target.closest('.history-item-delete')) {
                    this.loadChatHistory(history.id);
                }
            });
            
            // 删除历史对话
            const deleteBtn = historyItem.querySelector('.history-item-delete');
            deleteBtn.addEventListener('click', (e) => {
                e.stopPropagation();
                this.deleteChatHistory(history.id);
            });
            
            this.chatHistoryList.appendChild(historyItem);
        });
    }
    
    // 加载历史对话
    async loadChatHistory(historyId) {
        try {
            const response = await fetch(`${this.apiBaseUrl}/chat/messages?conversationId=${encodeURIComponent(historyId)}`);
            if (!response.ok) {
                throw new Error(`HTTP错误: ${response.status}`);
            }
            const payload = await response.json();
            const messages = payload.data || [];
            this.sessionId = historyId;
            this.currentChatHistory = messages.map(msg => ({
                type: msg.type === 'USER' ? 'user' : 'assistant',
                content: msg.content || '',
                references: msg.ragReferences || [],
                timestamp: msg.createdAt
            }));
            this.isCurrentChatFromHistory = true;

            if (this.chatMessages) {
                this.chatMessages.innerHTML = '';
                this.currentChatHistory.forEach(msg => {
                    this.addMessage(msg.type, msg.content, false, false, msg.references);
                });
            }

            this.checkAndSetCentered();
            this.renderChatHistory();
        } catch (error) {
            console.error('加载历史消息失败:', error);
            this.showNotification('加载历史消息失败: ' + error.message, 'error');
        }
    }
    
    // 删除历史对话
    async deleteChatHistory(historyId) {
        try {
            const response = await fetch(`${this.apiBaseUrl}/chat/${encodeURIComponent(historyId)}`, {
                method: 'DELETE'
            });
            if (!response.ok) {
                throw new Error(`HTTP错误: ${response.status}`);
            }
            if (this.sessionId === historyId) {
                this.currentChatHistory = [];
                if (this.chatMessages) {
                    this.chatMessages.innerHTML = '';
                }
                this.sessionId = null;
                this.checkAndSetCentered();
            }
            await this.loadChatHistories();
        } catch (error) {
            console.error('删除历史对话失败:', error);
            this.showNotification('删除历史对话失败: ' + error.message, 'error');
        }
    }

    // 切换模式下拉菜单
    toggleModeDropdown() {
        if (this.modeSelectorBtn && this.modeDropdown) {
            const wrapper = this.modeSelectorBtn.closest('.mode-selector-wrapper');
            if (wrapper) {
                wrapper.classList.toggle('active');
            }
        }
    }

    // 关闭模式下拉菜单
    closeModeDropdown() {
        if (this.modeSelectorBtn && this.modeDropdown) {
            const wrapper = this.modeSelectorBtn.closest('.mode-selector-wrapper');
            if (wrapper) {
                wrapper.classList.remove('active');
            }
        }
    }

    // 选择模式
    selectMode(mode) {
        if (this.isStreaming) {
            this.showNotification('请等待当前对话完成后再切换模式', 'warning');
            return;
        }
        
        this.currentMode = mode;
        this.updateUI();
        
        const modeNames = {
            'quick': '快速',
            'stream': '流式'
        };
        
        this.showNotification(`已切换到${modeNames[mode]}模式`, 'info');
    }

    // 更新UI
    updateUI() {
        // 更新模式选择器显示
        if (this.currentModeText) {
            const modeNames = {
                'quick': '快速',
                'stream': '流式'
            };
            this.currentModeText.textContent = modeNames[this.currentMode] || '快速';
        }
        
        // 更新下拉菜单选中状态
        const dropdownItems = document.querySelectorAll('.dropdown-item');
        dropdownItems.forEach(item => {
            const mode = item.getAttribute('data-mode');
            if (mode === this.currentMode) {
                item.classList.add('active');
            } else {
                item.classList.remove('active');
            }
        });
        
        // 更新发送按钮状态
        if (this.sendButton) {
            this.sendButton.disabled = this.isStreaming;
        }
        
        // 更新输入框状态
        if (this.messageInput) {
            this.messageInput.disabled = this.isStreaming;
            this.messageInput.placeholder = '问问智能OnCall助手';
        }
    }

    // 生成随机会话ID
    generateSessionId() {
        return 'session_' + Math.random().toString(36).substr(2, 9) + '_' + Date.now();
    }

    generateRequestId(prefix = 'req') {
        if (window.crypto && typeof window.crypto.randomUUID === 'function') {
            return `${prefix}_${window.crypto.randomUUID().replace(/-/g, '')}`;
        }
        return `${prefix}_${Math.random().toString(36).slice(2)}_${Date.now()}`;
    }

    // 发送消息
    async sendMessage() {
        let message = '';
        if (this.messageInput) {
            message = this.messageInput.value.trim();
        }
        
        if (!message) {
            this.showNotification('请输入消息内容', 'warning');
            return;
        }

        if (this.isStreaming) {
            this.showNotification('请等待当前对话完成', 'warning');
            return;
        }

        // 显示用户消息
        this.addMessage('user', message);
        
        // 清空输入框
        if (this.messageInput) {
            this.messageInput.value = '';
        }

        // 设置发送状态
        this.isStreaming = true;
        this.updateUI();

        try {
            if (this.currentMode === 'quick') {
                await this.sendQuickMessage(message);
            } else if (this.currentMode === 'stream') {
                await this.sendStreamMessage(message);
            }
        } catch (error) {
            console.error('发送消息失败:', error);
            this.addMessage('assistant', '抱歉，发送消息时出现错误：' + error.message);
        } finally {
            this.isStreaming = false;
            this.updateUI();
            
            // 如果当前对话是从历史记录加载的，更新历史记录
            if (this.isCurrentChatFromHistory && this.currentChatHistory.length > 0) {
                this.updateCurrentChatHistory();
                this.renderChatHistory(); // 更新历史对话列表显示
            }
        }
    }

    // 发送快速消息（普通对话）
    async sendQuickMessage(message) {
        // 添加等待提示消息
        const loadingMessage = this.addLoadingMessage('正在思考...');
        
        try {
            const response = await fetch(`${this.apiBaseUrl}/chat`, {
                method: 'POST',
                headers: {
                    'Content-Type': 'application/json',
                },
                body: JSON.stringify({
                    userId: this.currentUserId,
                    conversationId: this.sessionId,
                    Question: message
                })
            });

            if (!response.ok) {
                throw new Error(`HTTP错误: ${response.status}`);
            }

            const data = await response.json();
            console.log('[sendQuickMessage] 响应数据:', JSON.stringify(data));
            
            // 移除等待提示消息
            if (loadingMessage && loadingMessage.parentNode) {
                loadingMessage.parentNode.removeChild(loadingMessage);
            }
            
            // 统一响应格式：检查 data.code 或 data.message 判断请求是否成功
            if (data.code === 200 || data.message === 'success') {
                // data.data 是 ChatResponse 对象
                const chatResponse = data.data;
                
                if (chatResponse && chatResponse.success) {
                    if (chatResponse.conversationId) {
                        this.sessionId = chatResponse.conversationId;
                        this.isCurrentChatFromHistory = true;
                    }
                    // 成功：添加实际响应消息（即使 answer 为空也显示）
                    const answer = chatResponse.answer || '（无回复内容）';
                    this.addMessage('assistant', answer, false, true, chatResponse.references || []);
                    await this.loadChatHistories();
                } else if (chatResponse && chatResponse.errorMessage) {
                    // 业务错误
                    throw new Error(chatResponse.errorMessage);
                } else {
                    // 兜底：尝试显示任何可用内容
                    const fallbackAnswer = chatResponse?.answer || chatResponse?.errorMessage || '服务返回了空内容';
                    this.addMessage('assistant', fallbackAnswer);
                }
            } else {
                // HTTP 成功但业务失败
                throw new Error(data.message || '请求失败');
            }
        } catch (error) {
            // 出错时也要移除等待提示消息
            if (loadingMessage && loadingMessage.parentNode) {
                loadingMessage.parentNode.removeChild(loadingMessage);
            }
            throw error;
        }
    }

    // 发送流式消息
    async sendStreamMessage(message) {
        try {
            const response = await fetch(`${this.apiBaseUrl}/chat_stream`, {
                method: 'POST',
                headers: {
                    'Content-Type': 'application/json',
                },
                body: JSON.stringify({
                    userId: this.currentUserId,
                    conversationId: this.sessionId,
                    Question: message
                })
            });

            if (!response.ok) {
                throw new Error(`HTTP错误: ${response.status}`);
            }
            
            // 创建助手消息元素
            const assistantMessageElement = this.addMessage('assistant', '', true);
            let fullResponse = '';
            let streamReferences = [];

            // 处理流式响应
            const reader = response.body.getReader();
            const decoder = new TextDecoder();
            let buffer = '';
            let currentEvent = '';

            try {
                while (true) {
                    const { done, value } = await reader.read();
                    
                    if (done) {
                        // 流结束，使用统一的处理方法
                        this.handleStreamComplete(assistantMessageElement, fullResponse, streamReferences);
                        await this.loadChatHistories();
                        break;
                    }

                    // 解码数据并添加到缓冲区
                    buffer += decoder.decode(value, { stream: true });
                    
                    // 按行分割处理
                    const lines = buffer.split('\n');
                    // 保留最后一行（可能不完整）
                    buffer = lines.pop() || '';
                    
                    for (const line of lines) {
                        if (line.trim() === '') continue;
                        
                        console.log('[SSE调试] 收到行:', line);
                        
                        // 解析SSE格式
                        if (line.startsWith('id:')) {
                            console.log('[SSE调试] 解析到ID');
                            continue;
                        } else if (line.startsWith('event:')) {
                            // 兼容 "event:message" 和 "event: message" 两种格式
                            currentEvent = line.substring(6).trim();
                            console.log('[SSE调试] 解析到事件类型:', currentEvent);
                            // 注意：后端统一使用 "message" 事件名，真正的类型在 data 的 JSON 中
                            continue;
                        } else if (line.startsWith('data:')) {
                            // 兼容 "data:xxx" 和 "data: xxx" 两种格式
                            const rawData = line.substring(5).trim();
                            console.log('[SSE调试] 解析到数据, currentEvent:', currentEvent, ', rawData:', rawData);
                            
                            // 兼容旧格式 [DONE] 标记
                            if (rawData.startsWith('[DONE]:')) {
                                const conversationId = rawData.substring(7).trim();
                                if (conversationId) {
                                    this.sessionId = conversationId;
                                    this.isCurrentChatFromHistory = true;
                                }
                                this.handleStreamComplete(assistantMessageElement, fullResponse, streamReferences);
                                await this.loadChatHistories();
                                return;
                            }
                            if (rawData === '[DONE]') {
                                // 流结束标记，将内容转换为Markdown渲染
                                this.handleStreamComplete(assistantMessageElement, fullResponse, streamReferences);
                                await this.loadChatHistories();
                                return;
                            }

                            if (rawData.startsWith('[REFERENCE]:')) {
                                try {
                                    streamReferences = JSON.parse(rawData.substring(12).trim());
                                    this.renderReferences(assistantMessageElement, streamReferences);
                                } catch (e) {
                                    console.error('解析引用数据失败:', e);
                                }
                                continue;
                            }
                            
                            // 处理 SSE 数据
                            try {
                                // 尝试解析为 SseMessage 格式的 JSON
                                const sseMessage = JSON.parse(rawData);
                                console.log('[SSE调试] 解析JSON成功:', sseMessage);
                                
                                if (sseMessage && typeof sseMessage.type === 'string') {
                                    if (sseMessage.type === 'content') {
                                        const content = sseMessage.data || '';
                                        fullResponse += content;
                                        console.log('[SSE调试] 添加内容:', content);
                                        
                                        // 实时渲染 Markdown
                                        if (assistantMessageElement) {
                                            const messageContent = assistantMessageElement.querySelector('.message-content');
                                            messageContent.innerHTML = this.renderMarkdown(fullResponse);
                                            // 高亮代码块
                                            this.highlightCodeBlocks(messageContent);
                                            this.scrollToBottom();
                                        }
                                    } else if (sseMessage.type === 'done') {
                                        console.log('[SSE调试] 收到done标记，流结束');
                                        if (sseMessage.data) {
                                            this.sessionId = sseMessage.data;
                                            this.isCurrentChatFromHistory = true;
                                        }
                                        this.handleStreamComplete(assistantMessageElement, fullResponse, streamReferences);
                                        await this.loadChatHistories();
                                        return;
                                    } else if (sseMessage.type === 'references') {
                                        streamReferences = Array.isArray(sseMessage.data) ? sseMessage.data : [];
                                        this.renderReferences(assistantMessageElement, streamReferences);
                                    } else if (sseMessage.type === 'error') {
                                        console.error('[SSE调试] 收到错误:', sseMessage.data);
                                        if (assistantMessageElement) {
                                            const messageContent = assistantMessageElement.querySelector('.message-content');
                                            messageContent.innerHTML = this.renderMarkdown('错误: ' + (sseMessage.data || '未知错误'));
                                        }
                                        return;
                                    }
                                } else {
                                    // 不是标准 SseMessage 格式，尝试兼容处理
                                    console.log('[SSE调试] 非标准格式，尝试兼容处理');
                                    fullResponse += rawData;
                                    if (assistantMessageElement) {
                                        const messageContent = assistantMessageElement.querySelector('.message-content');
                                        messageContent.innerHTML = this.renderMarkdown(fullResponse);
                                        this.highlightCodeBlocks(messageContent);
                                        this.scrollToBottom();
                                    }
                                }
                            } catch (e) {
                                // JSON 解析失败，尝试兼容旧格式
                                console.log('[SSE调试] JSON解析失败，使用兼容模式:', e.message);
                                if (rawData === '') {
                                    fullResponse += '\n';
                                } else {
                                    fullResponse += rawData;
                                }
                                
                                if (assistantMessageElement) {
                                    const messageContent = assistantMessageElement.querySelector('.message-content');
                                    messageContent.innerHTML = this.renderMarkdown(fullResponse);
                                    this.highlightCodeBlocks(messageContent);
                                    this.scrollToBottom();
                                }
                            }
                        }
                    }
                }
            } finally {
                reader.releaseLock();
            }
        } catch (error) {
            throw error;
        }
    }

    // 添加消息到聊天界面
    addMessage(type, content, isStreaming = false, saveToHistory = true, references = []) {
        // 检查是否是第一条消息，如果是则移除居中样式
        const isFirstMessage = this.chatMessages && this.chatMessages.querySelectorAll('.message').length === 0;
        
        // 保存消息到当前对话历史（如果不是流式消息且需要保存）
        if (!isStreaming && saveToHistory && content) {
            this.currentChatHistory.push({
                type: type,
                content: content,
                references: references || [],
                timestamp: new Date().toISOString()
            });
        }
        
        const messageDiv = document.createElement('div');
        messageDiv.className = `message ${type}${isStreaming ? ' streaming' : ''}`;

        // 如果是assistant消息，添加头像图标
        if (type === 'assistant') {
            const messageAvatar = document.createElement('div');
            messageAvatar.className = 'message-avatar';
            messageAvatar.innerHTML = `
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
                    <path d="M12 2L15.09 8.26L22 9.27L17 14.14L18.18 21.02L12 17.77L5.82 21.02L7 14.14L2 9.27L8.91 8.26L12 2Z" fill="white"/>
                </svg>
            `;
            messageDiv.appendChild(messageAvatar);
        }

        // 创建消息内容包装器
        const messageContentWrapper = document.createElement('div');
        messageContentWrapper.className = 'message-content-wrapper';

        const messageContent = document.createElement('div');
        messageContent.className = 'message-content';
        
        // 如果是assistant消息且不是流式消息，使用Markdown渲染
        if (type === 'assistant' && !isStreaming) {
            messageContent.innerHTML = this.renderMarkdown(content);
            // 高亮代码块
            this.highlightCodeBlocks(messageContent);
            this.decorateAcademicSearchResults(messageContent);
        } else {
            // 用户消息或流式消息使用纯文本
            messageContent.textContent = content;
        }

        messageContentWrapper.appendChild(messageContent);
        messageDiv.appendChild(messageContentWrapper);
        if (type === 'assistant' && references && references.length > 0) {
            this.renderReferences(messageDiv, references);
        }

        if (this.chatMessages) {
            this.chatMessages.appendChild(messageDiv);
            
            // 如果是第一条消息，移除居中样式并添加动画
            if (isFirstMessage && this.chatContainer) {
                this.chatContainer.classList.remove('centered');
                // 添加动画类
                this.chatContainer.style.transition = 'all 0.5s ease';
            }
            
            this.scrollToBottom();
        }

        return messageDiv;
    }

    renderReferences(messageElement, references = []) {
        if (!messageElement || !references || references.length === 0) {
            return;
        }

        const wrapper = messageElement.querySelector('.message-content-wrapper');
        if (!wrapper) {
            return;
        }

        const existing = wrapper.querySelector('.message-references');
        if (existing) {
            existing.remove();
        }

        const uniqueRefs = [];
        const seen = new Set();
        for (const reference of references) {
            const key = `${reference.documentTitle || ''}|${reference.url || reference.source || ''}`;
            if (!seen.has(key)) {
                seen.add(key);
                uniqueRefs.push(reference);
            }
        }

        const referencesDiv = document.createElement('div');
        referencesDiv.className = 'message-references';
        referencesDiv.innerHTML = `
            <div class="references-label">参考来源：</div>
            <div class="references-list">
                ${uniqueRefs.map((reference, index) => this.renderReferenceItem(reference, index)).join('')}
            </div>
        `;
        wrapper.appendChild(referencesDiv);
        this.scrollToBottom();
    }

    renderReferenceItem(reference, index) {
        const title = reference.documentTitle || reference.source || '未知文档';
        const url = reference.url || reference.source || '#';
        return `
            <a href="${this.escapeHtml(url)}" target="_blank" class="reference-item" title="${this.escapeHtml(title)}">
                <span class="reference-index">[${index + 1}]</span>
                <span class="reference-title">${this.escapeHtml(title)}</span>
            </a>
        `;
    }

    // 添加带加载动画的消息
    addLoadingMessage(content) {
        const messageDiv = document.createElement('div');
        messageDiv.className = 'message assistant';

        // 添加头像图标
        const messageAvatar = document.createElement('div');
        messageAvatar.className = 'message-avatar';
        messageAvatar.innerHTML = `
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
                <path d="M12 2L15.09 8.26L22 9.27L17 14.14L18.18 21.02L12 17.77L5.82 21.02L7 14.14L2 9.27L8.91 8.26L12 2Z" fill="white"/>
            </svg>
        `;
        messageDiv.appendChild(messageAvatar);

        // 创建消息内容包装器
        const messageContentWrapper = document.createElement('div');
        messageContentWrapper.className = 'message-content-wrapper';

        const messageContent = document.createElement('div');
        messageContent.className = 'message-content loading-message-content';
        
        // 创建文本和动画容器
        const textSpan = document.createElement('span');
        textSpan.textContent = content;
        
        // 创建旋转动画图标
        const loadingIcon = document.createElement('span');
        loadingIcon.className = 'loading-spinner-icon';
        loadingIcon.innerHTML = `
            <svg width="16" height="16" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
                <path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18c-4.41 0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8z" fill="currentColor" opacity="0.2"/>
                <path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10c1.54 0 3-.36 4.28-1l-1.5-2.6C13.64 19.62 12.84 20 12 20c-4.41 0-8-3.59-8-8s3.59-8 8-8c.84 0 1.64.38 2.18 1l1.5-2.6C13 2.36 12.54 2 12 2z" fill="currentColor"/>
            </svg>
        `;
        
        messageContent.appendChild(textSpan);
        messageContent.appendChild(loadingIcon);
        messageContentWrapper.appendChild(messageContent);
        messageDiv.appendChild(messageContentWrapper);

        if (this.chatMessages) {
            this.chatMessages.appendChild(messageDiv);
            
            // 如果是第一条消息，移除居中样式
            const isFirstMessage = this.chatMessages.querySelectorAll('.message').length === 1;
            if (isFirstMessage && this.chatContainer) {
                this.chatContainer.classList.remove('centered');
                this.chatContainer.style.transition = 'all 0.5s ease';
            }
            
            this.scrollToBottom();
        }

        return messageDiv;
    }

    updateLoadingMessage(messageElement, content, references = []) {
        if (!messageElement) {
            this.addMessage('assistant', content, false, true, references);
            return;
        }
        const messageContent = messageElement.querySelector('.message-content');
        if (messageContent) {
            messageContent.classList.remove('loading-message-content');
            messageContent.innerHTML = this.renderMarkdown(content);
            this.highlightCodeBlocks(messageContent);
            this.decorateAcademicSearchResults(messageContent);
        }
        this.renderReferences(messageElement, references);
        if (content) {
            this.currentChatHistory.push({
                type: 'assistant',
                content: content,
                references: references || [],
                timestamp: new Date().toISOString()
            });
        }
        this.scrollToBottom();
    }
    
    // 检查并设置居中样式
    checkAndSetCentered() {
        if (this.chatMessages && this.chatContainer) {
            const hasMessages = this.chatMessages.querySelectorAll('.message').length > 0;
            if (!hasMessages) {
                this.chatContainer.classList.add('centered');
            } else {
                this.chatContainer.classList.remove('centered');
            }
        }
    }

    // 滚动到底部
    scrollToBottom() {
        if (this.chatMessages) {
            this.chatMessages.scrollTop = this.chatMessages.scrollHeight;
        }
    }

    // 处理流式传输完成
    handleStreamComplete(assistantMessageElement, fullResponse, references = []) {
        if (assistantMessageElement) {
            assistantMessageElement.classList.remove('streaming');
            const messageContent = assistantMessageElement.querySelector('.message-content');
            if (messageContent) {
                messageContent.innerHTML = this.renderMarkdown(fullResponse);
                // 高亮代码块
                this.highlightCodeBlocks(messageContent);
                this.decorateAcademicSearchResults(messageContent);
            }
            this.renderReferences(assistantMessageElement, references);
        }
        // 保存流式消息到历史记录
        if (fullResponse) {
            this.currentChatHistory.push({
                type: 'assistant',
                content: fullResponse,
                references: references || [],
                timestamp: new Date().toISOString()
            });
            // 如果当前对话是从历史记录加载的，更新历史记录
            if (this.isCurrentChatFromHistory) {
                this.updateCurrentChatHistory();
                this.renderChatHistory();
            }
        }
    }

    // 显示通知
    showNotification(message, type = 'info') {
        // 创建通知元素
        const notification = document.createElement('div');
        notification.className = `notification ${type}`;
        notification.textContent = message;
        notification.style.cssText = `
            position: fixed;
            top: 20px;
            right: 20px;
            padding: 15px 20px;
            border-radius: 8px;
            color: white;
            font-weight: 500;
            z-index: 10000;
            animation: slideIn 0.3s ease;
            max-width: 300px;
        `;

        // 根据类型设置颜色（Google Material Design配色）
        const colors = {
            info: '#1a73e8',
            success: '#34a853',
            warning: '#fbbc04',
            error: '#ea4335'
        };
        notification.style.backgroundColor = colors[type] || colors.info;

        // 添加到页面
        document.body.appendChild(notification);

        // 3秒后自动移除
        setTimeout(() => {
            notification.style.animation = 'slideOut 0.3s ease';
            setTimeout(() => {
                if (notification.parentNode) {
                    notification.parentNode.removeChild(notification);
                }
            }, 300);
        }, 3000);
    }

    // 处理文件选择（会话内上传）
    handleFileSelect(event) {
        const file = event.target.files[0];
        if (file) {
            // 验证文件格式
            if (!this.validateFileType(file)) {
                this.showNotification('只支持上传 TXT、Markdown (.md) 或 PDF 格式的文件', 'error');
                this.fileInput.value = '';
                return;
            }
            this.uploadFile(file);
        }
    }

    // 处理全局文件选择
    handleGlobalFileSelect(event) {
        const file = event.target.files[0];
        if (file) {
            if (!this.validateFileType(file)) {
                this.showNotification('只支持上传 TXT、Markdown (.md) 或 PDF 格式的文件', 'error');
                this.globalFileInput.value = '';
                return;
            }
            this.uploadGlobalFile(file);
        }
    }

    // 验证文件类型
    validateFileType(file) {
        const fileName = file.name.toLowerCase();
        const allowedExtensions = ['.txt', '.md', '.markdown', '.pdf'];
        return allowedExtensions.some(ext => fileName.endsWith(ext));
    }

    // 上传文件到知识库（会话级 —— 必须带 conversationId）
    async uploadFile(file) {
        // 再次验证文件类型（双重保险）
        if (!this.validateFileType(file)) {
            this.showNotification('只支持上传 TXT、Markdown (.md) 或 PDF 格式的文件', 'error');
            return;
        }

        // 验证文件大小（限制为50MB）
        const maxSize = 50 * 1024 * 1024;
        if (file.size > maxSize) {
            this.showNotification('文件大小不能超过50MB', 'error');
            return;
        }

        // 锁定前端并显示上传遮罩层
        this.isStreaming = true;
        this.updateUI();
        this.showUploadOverlay(true, file.name);

        try {
            // 如果没有 sessionId，先创建一个会话
            if (!this.sessionId) {
                const convResponse = await fetch(`${this.apiBaseUrl}/chat/create`, {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ userId: this.currentUserId, title: file.name })
                });
                if (convResponse.ok) {
                    const convData = await convResponse.json();
                    if (convData.code === 200 && convData.data) {
                        this.sessionId = convData.data;
                        this.isCurrentChatFromHistory = true;
                        this.checkAndSetCentered();
                        await this.loadChatHistories();
                    }
                }
            }

            // 创建 FormData
            const formData = new FormData();
            formData.append('file', file);
            if (this.sessionId) {
                formData.append('conversationId', this.sessionId);
            }

            // 发送上传请求
            const response = await fetch(`${this.apiBaseUrl}/upload`, {
                method: 'POST',
                body: formData
            });

            if (!response.ok) {
                throw new Error(`HTTP错误: ${response.status}`);
            }

            const data = await response.json();

            if ((data.code === 200 || data.message === 'success') && data.data) {
                // 在聊天界面显示上传成功消息
                const successMessage = `📎 ${file.name} 已上传到当前会话知识库`;
                this.addMessage('assistant', successMessage, false, true);
            } else {
                throw new Error(data.message || '上传失败');
            }
        } catch (error) {
            console.error('文件上传失败:', error);
            this.showNotification('文件上传失败: ' + error.message, 'error');
        } finally {
            // 清空文件输入
            if (this.fileInput) {
                this.fileInput.value = '';
            }
            // 解锁前端
            this.isStreaming = false;
            this.showUploadOverlay(false);
            this.updateUI();
        }
    }

    // 全局文件上传（不关联任何会话，所有会话均可检索）
    async uploadGlobalFile(file) {
        if (!this.validateFileType(file)) {
            this.showNotification('只支持上传 TXT、Markdown (.md) 或 PDF 格式的文件', 'error');
            return;
        }

        const maxSize = 50 * 1024 * 1024;
        if (file.size > maxSize) {
            this.showNotification('文件大小不能超过50MB', 'error');
            return;
        }

        this.isStreaming = true;
        this.updateUI();
        this.showUploadOverlay(true, file.name);

        try {
            const formData = new FormData();
            formData.append('file', file);

            const response = await fetch(`${this.apiBaseUrl}/upload/global`, {
                method: 'POST',
                body: formData
            });

            if (!response.ok) {
                throw new Error(`HTTP错误: ${response.status}`);
            }

            const data = await response.json();

            if ((data.code === 200 || data.message === 'success') && data.data) {
                this.showNotification(`📚 ${file.name} 已上传到全局知识库`, 'success');
            } else {
                throw new Error(data.message || '上传失败');
            }
        } catch (error) {
            console.error('全局文件上传失败:', error);
            this.showNotification('全局文件上传失败: ' + error.message, 'error');
        } finally {
            if (this.globalFileInput) {
                this.globalFileInput.value = '';
            }
            this.isStreaming = false;
            this.showUploadOverlay(false);
            this.updateUI();
        }
    }

    // 格式化文件大小
    formatFileSize(bytes) {
        if (bytes === 0) return '0 Bytes';
        const k = 1024;
        const sizes = ['Bytes', 'KB', 'MB', 'GB'];
        const i = Math.floor(Math.log(bytes) / Math.log(k));
        return Math.round(bytes / Math.pow(k, i) * 100) / 100 + ' ' + sizes[i];
    }

    // 发送智能运维请求（SSE 流式模式）
    async sendAIOpsRequest(loadingMessageElement, userRequest) {
        try {
            const requestId = this.generateRequestId('aiops_req');
            const traceId = this.generateRequestId('aiops_trace');
            const requestBody = {
                userId: this.currentUserId,
                conversationId: this.sessionId,
                userRequest: userRequest || '请查询近15分钟腾讯云CLS日志，并结合当前Prometheus告警和内部文档生成告警分析报告。',
                timeRange: {
                    relativeMinutes: 15
                },
                traceId,
                requestId,
                mode: 'standard'
            };

            const response = await fetch(`${this.apiBaseUrl}/ai_ops`, {
                method: 'POST',
                headers: {
                    'Content-Type': 'application/json',
                },
                body: JSON.stringify(requestBody)
            });

            if (!response.ok) {
                throw new Error(`HTTP错误: ${response.status}`);
            }

            let fullResponse = '';

            // 处理 SSE 流式响应
            const reader = response.body.getReader();
            const decoder = new TextDecoder();
            let buffer = '';
            let currentEvent = 'message'; // 默认事件类型为 message
            const handleDone = (conversationId) => {
                if (conversationId) {
                    this.sessionId = conversationId;
                    this.isCurrentChatFromHistory = true;
                }
                console.log('AI Ops 流完成，最终内容长度:', fullResponse.length, 'conversationId:', conversationId);
                this.updateAIOpsMessage(loadingMessageElement, fullResponse, []);
                this.loadChatHistories();
            };

            try {
                while (true) {
                    const { done, value } = await reader.read();
                    
                    if (done) {
                        // 流结束，更新最终内容
                        if (fullResponse) {
                            console.log('AI Ops 流结束，更新最终内容，长度:', fullResponse.length);
                            this.updateAIOpsMessage(loadingMessageElement, fullResponse, []);
                        }
                        break;
                    }

                    // 解码数据并添加到缓冲区
                    buffer += decoder.decode(value, { stream: true });
                    
                    // 按行分割处理
                    const lines = buffer.split('\n');
                    // 保留最后一行（可能不完整）
                    buffer = lines.pop() || '';
                    
                    for (const line of lines) {
                        if (line.trim() === '') continue;
                        
                        console.log('[AI Ops SSE] 收到行:', line);
                        
                        // 解析 SSE 格式
                        if (line.startsWith('id:')) {
                            continue;
                        } else if (line.startsWith('event:')) {
                            currentEvent = line.substring(6).trim();
                            console.log('[AI Ops SSE] 事件类型:', currentEvent);
                            continue;
                        } else if (line.startsWith('data:')) {
                            const rawData = line.substring(5).trim();
                            console.log('[AI Ops SSE] 数据:', rawData, ', currentEvent:', currentEvent);
                            
                            // 解析可能包含多个JSON对象的数据
                            const processJsonMessages = (data) => {
                                const jsonPattern = /\{"type"\s*:\s*"[^"]+"\s*,\s*"data"\s*:\s*(?:"[^"]*"|null)\}/g;
                                const matches = data.match(jsonPattern);
                                
                                if (matches && matches.length > 0) {
                                    console.log('[AI Ops SSE] 匹配到', matches.length, '个JSON对象');
                                    for (const jsonStr of matches) {
                                        try {
                                            const sseMessage = JSON.parse(jsonStr);
                                            if (sseMessage.type === 'content') {
                                                fullResponse += sseMessage.data || '';
                                            } else if (sseMessage.type === 'done') {
                                                handleDone(sseMessage.data);
                                                return true;
                                            } else if (sseMessage.type === 'error') {
                                                throw new Error(sseMessage.data || '智能运维分析失败');
                                            }
                                        } catch (e) {
                                            if (e.message.includes('智能运维')) throw e;
                                            console.log('[AI Ops SSE] 单个JSON解析失败:', jsonStr);
                                        }
                                    }
                                    if (loadingMessageElement) {
                                        this.updateAIOpsStreamContent(loadingMessageElement, fullResponse);
                                    }
                                    return false;
                                }
                                return null;
                            };
                            
                            const result = processJsonMessages(rawData);
                            if (result === true) {
                                return; // 流结束
                            } else if (result === null) {
                                // 没有匹配到多个JSON，尝试单个JSON解析
                                try {
                                    const sseMessage = JSON.parse(rawData);
                                    if (sseMessage && sseMessage.type) {
                                        if (sseMessage.type === 'content') {
                                            fullResponse += sseMessage.data || '';
                                            if (loadingMessageElement) {
                                                this.updateAIOpsStreamContent(loadingMessageElement, fullResponse);
                                            }
                                        } else if (sseMessage.type === 'done') {
                                            handleDone(sseMessage.data);
                                            return;
                                        } else if (sseMessage.type === 'error') {
                                            throw new Error(sseMessage.data || '智能运维分析失败');
                                        }
                                    } else {
                                        fullResponse += rawData;
                                        if (loadingMessageElement) {
                                            this.updateAIOpsStreamContent(loadingMessageElement, fullResponse);
                                        }
                                    }
                                } catch (e) {
                                    if (e.message.includes('智能运维')) throw e;
                                    // 非 JSON 格式，直接追加原始数据
                                    fullResponse += rawData;
                                    if (loadingMessageElement) {
                                        this.updateAIOpsStreamContent(loadingMessageElement, fullResponse);
                                    }
                                }
                            }
                        }
                    }
                }
            } finally {
                reader.releaseLock();
            }
        } catch (error) {
            throw error;
        }
    }

    // 更新智能运维流式内容（实时显示）
    updateAIOpsStreamContent(messageElement, content) {
        if (!messageElement) return;
        
        // 添加 aiops-message 类
        messageElement.classList.add('aiops-message');
        
        const messageContentWrapper = messageElement.querySelector('.message-content-wrapper');
        if (messageContentWrapper) {
            let messageContent = messageContentWrapper.querySelector('.message-content');
            if (!messageContent) {
                messageContent = document.createElement('div');
                messageContent.className = 'message-content';
                messageContentWrapper.appendChild(messageContent);
            }
            // 流式显示时使用纯文本
            messageContent.textContent = content;
            this.scrollToBottom();
        }
    }

    // 更新智能运维消息（带折叠详情）
    updateAIOpsMessage(messageElement, response, details) {
        console.log('updateAIOpsMessage 被调用');
        console.log('messageElement:', messageElement);
        console.log('response:', response);
        console.log('response length:', response ? response.length : 0);
        console.log('details:', details);
        
        if (!messageElement) {
            // 如果没有传入消息元素，则创建新消息
            console.log('messageElement 为空，创建新消息');
            return this.addAIOpsMessage(response, details);
        }

        // 添加aiops-message类
        messageElement.classList.add('aiops-message');

        // 获取消息内容包装器
        const messageContentWrapper = messageElement.querySelector('.message-content-wrapper');
        if (!messageContentWrapper) {
            console.error('未找到 message-content-wrapper');
            return;
        }

        // 清空现有内容（保留消息内容容器）
        const messageContent = messageContentWrapper.querySelector('.message-content');
        if (!messageContent) {
            console.error('未找到 message-content');
            return;
        }

        // 移除加载动画相关的类和内容
        messageContent.classList.remove('loading-message-content');
        messageContent.textContent = '';
        
        // 移除加载图标（如果存在）
        const loadingIcon = messageContent.querySelector('.loading-spinner-icon');
        if (loadingIcon) {
            loadingIcon.remove();
        }

        // 详情部分（可折叠）- 先显示
        if (details && details.length > 0) {
            // 检查是否已存在详情容器
            let detailsContainer = messageElement.querySelector('.aiops-details');
            if (!detailsContainer) {
                detailsContainer = document.createElement('div');
                detailsContainer.className = 'aiops-details';
                messageContentWrapper.insertBefore(detailsContainer, messageContent);
            } else {
                // 清空现有详情
                detailsContainer.innerHTML = '';
            }

            const detailsToggle = document.createElement('div');
            detailsToggle.className = 'details-toggle';
            detailsToggle.innerHTML = `
                <svg class="toggle-icon" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
                    <path d="M9 18L15 12L9 6" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                <span>查看详细步骤 (${details.length}条)</span>
            `;

            const detailsContent = document.createElement('div');
            detailsContent.className = 'details-content';
            
            details.forEach((detail, index) => {
                const detailItem = document.createElement('div');
                detailItem.className = 'detail-item';
                detailItem.innerHTML = `<strong>步骤 ${index + 1}:</strong> ${this.escapeHtml(detail)}`;
                detailsContent.appendChild(detailItem);
            });

            // 点击切换折叠状态
            detailsToggle.addEventListener('click', () => {
                detailsContent.classList.toggle('expanded');
                detailsToggle.classList.toggle('expanded');
            });

            detailsContainer.appendChild(detailsToggle);
            detailsContainer.appendChild(detailsContent);
        }

        // 更新主要响应内容（使用Markdown渲染）
        console.log('开始渲染 Markdown');
        const renderedHtml = this.renderMarkdown(response);
        console.log('Markdown 渲染完成，HTML 长度:', renderedHtml ? renderedHtml.length : 0);
        messageContent.innerHTML = renderedHtml;
        console.log('innerHTML 已设置');
        // 高亮代码块
        this.highlightCodeBlocks(messageContent);
        this.decorateAcademicSearchResults(messageContent);
        console.log('代码块高亮完成');
        
        // 保存到历史记录
        this.currentChatHistory.push({
            type: 'assistant',
            content: response,
            timestamp: new Date().toISOString()
        });
        
        this.scrollToBottom();
        return messageElement;
    }

    // 添加智能运维消息（带折叠详情）- 保留用于兼容性
    addAIOpsMessage(response, details) {
        const messageDiv = document.createElement('div');
        messageDiv.className = 'message assistant aiops-message';

        // 添加头像图标
        const messageAvatar = document.createElement('div');
        messageAvatar.className = 'message-avatar';
        messageAvatar.innerHTML = `
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
                <path d="M12 2L15.09 8.26L22 9.27L17 14.14L18.18 21.02L12 17.77L5.82 21.02L7 14.14L2 9.27L8.91 8.26L12 2Z" fill="white"/>
            </svg>
        `;
        messageDiv.appendChild(messageAvatar);

        // 创建消息内容包装器
        const messageContentWrapper = document.createElement('div');
        messageContentWrapper.className = 'message-content-wrapper';

        // 详情部分（可折叠）- 先显示
        if (details && details.length > 0) {
            const detailsContainer = document.createElement('div');
            detailsContainer.className = 'aiops-details';

            const detailsToggle = document.createElement('div');
            detailsToggle.className = 'details-toggle';
            detailsToggle.innerHTML = `
                <svg class="toggle-icon" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">
                    <path d="M9 18L15 12L9 6" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                <span>查看详细步骤 (${details.length}条)</span>
            `;

            const detailsContent = document.createElement('div');
            detailsContent.className = 'details-content';
            
            details.forEach((detail, index) => {
                const detailItem = document.createElement('div');
                detailItem.className = 'detail-item';
                detailItem.innerHTML = `<strong>步骤 ${index + 1}:</strong> ${this.escapeHtml(detail)}`;
                detailsContent.appendChild(detailItem);
            });

            // 点击切换折叠状态
            detailsToggle.addEventListener('click', () => {
                detailsContent.classList.toggle('expanded');
                detailsToggle.classList.toggle('expanded');
            });

            detailsContainer.appendChild(detailsToggle);
            detailsContainer.appendChild(detailsContent);
            messageContentWrapper.appendChild(detailsContainer);
        }

        // 主要响应内容 - 后显示（使用Markdown渲染）
        const messageContent = document.createElement('div');
        messageContent.className = 'message-content';
        messageContent.innerHTML = this.renderMarkdown(response);
        // 高亮代码块
        this.highlightCodeBlocks(messageContent);
        this.decorateAcademicSearchResults(messageContent);
        messageContentWrapper.appendChild(messageContent);
        messageDiv.appendChild(messageContentWrapper);
        
        if (this.chatMessages) {
            this.chatMessages.appendChild(messageDiv);
            this.scrollToBottom();
        }

        return messageDiv;
    }

    // HTML转义
    escapeHtml(text) {
        const div = document.createElement('div');
        div.textContent = text;
        return div.innerHTML;
    }

    // HTML 属性转义（处理双引号、单引号等）
    escapeAttr(text) {
        return String(text)
            .replace(/&/g, '&amp;')
            .replace(/"/g, '&quot;')
            .replace(/'/g, '&#39;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;');
    }

    // 触发智能运维（点击智能运维按钮时直接调用）
    async triggerAIOps() {
        if (this.isStreaming) {
            this.showNotification('请等待当前操作完成', 'warning');
            return;
        }

        const aiOpsUserRequest = (this.messageInput?.value || '').trim();

        // 新建对话
        this.newChat();
        
        // 添加"分析中..."的消息（带旋转动画）
        const loadingMessage = this.addLoadingMessage('分析中...');
        this.currentAIOpsMessage = loadingMessage; // 保存消息引用用于后续更新
        
        // 设置发送状态
        this.isStreaming = true;
        this.updateUI();

        try {
            await this.sendAIOpsRequest(loadingMessage, aiOpsUserRequest);
        } catch (error) {
            console.error('智能运维分析失败:', error);
            // 更新消息为错误信息
            if (loadingMessage) {
                const messageContent = loadingMessage.querySelector('.message-content');
                if (messageContent) {
                    messageContent.textContent = '抱歉，智能运维分析时出现错误：' + error.message;
                }
            }
        } finally {
            this.isStreaming = false;
            this.currentAIOpsMessage = null;
            this.updateUI();
        }
    }

    // 显示/隐藏加载遮罩层
    showLoadingOverlay(show) {
        if (this.loadingOverlay) {
            if (show) {
                this.loadingOverlay.style.display = 'flex';
                // 更新文字为智能运维
                const loadingText = this.loadingOverlay.querySelector('.loading-text');
                const loadingSubtext = this.loadingOverlay.querySelector('.loading-subtext');
                if (loadingText) loadingText.textContent = '智能运维分析中，请稍候...';
                if (loadingSubtext) loadingSubtext.textContent = '后端正在处理，请耐心等待';
                // 防止页面滚动
                document.body.style.overflow = 'hidden';
            } else {
                this.loadingOverlay.style.display = 'none';
                // 恢复页面滚动
                document.body.style.overflow = '';
            }
        }
    }

    // 显示/隐藏上传遮罩层
    showUploadOverlay(show, fileName = '') {
        if (this.loadingOverlay) {
            if (show) {
                this.loadingOverlay.style.display = 'flex';
                // 更新文字为上传中
                const loadingText = this.loadingOverlay.querySelector('.loading-text');
                const loadingSubtext = this.loadingOverlay.querySelector('.loading-subtext');
                if (loadingText) loadingText.textContent = '正在上传文件...';
                if (loadingSubtext) loadingSubtext.textContent = fileName ? `上传: ${fileName}` : '请稍候';
                // 防止页面滚动
                document.body.style.overflow = 'hidden';
            } else {
                this.loadingOverlay.style.display = 'none';
                // 恢复页面滚动
                document.body.style.overflow = '';
            }
        }
    }

    // ==================== 论文推送 ====================

    openResearchFeedModal() {
        if (!this.researchFeedModal) return;
        this.researchFeedModal.style.display = 'flex';
        this.researchFeedModal.setAttribute('aria-hidden', 'false');
        this.researchFeedList.innerHTML = '';
        this.researchFeedSessionId = null;
        this.researchFeedSelectedItems = [];
        this.researchFeedSelectedUrls.clear();
        this.researchFeedAllItems = [];
        this.researchFeedFilterSource = 'all';
        this.resetFilterButtons();
        this.updateImportBtnCount();
        if (this.researchFeedHint) {
            this.researchFeedHint.textContent = '点击下方按钮，从 arXiv 与 GitHub 拉取最近 30 天内与养殖智能化相关的论文与仓库。';
        }
        if (this.researchFeedMoreBtn) this.researchFeedMoreBtn.disabled = true;
        this.hideConvPicker();
        this.loadCachedResearchFeed(++this.researchFeedLoadToken);
    }

    closeResearchFeedModal() {
        if (!this.researchFeedModal) return;
        this.researchFeedModal.style.display = 'none';
        this.researchFeedModal.setAttribute('aria-hidden', 'true');
    }

    async loadCachedResearchFeed(loadToken) {
        if (!this.researchFeedList) return;
        this.researchFeedList.innerHTML = '<li class="research-feed-item">正在读取缓存...</li>';
        try {
            const res = await fetch(`${this.apiBaseUrl}/research-feed/cached`, {
                method: 'GET',
                headers: { Accept: 'application/json' },
            });
            const json = await res.json();
            if (loadToken !== this.researchFeedLoadToken) return;
            const d = json.data;
            if (json.code !== 200 || !d || d.ok === false) {
                this.researchFeedList.innerHTML = '';
                if (this.researchFeedHint) {
                    this.researchFeedHint.textContent = (d && d.error) || json.message || '暂无缓存，请点击获取最新。';
                }
                return;
            }
            this.researchFeedSessionId = d.sessionId || null;
            this.applyResearchFeedMeta(d);
            this.renderResearchFeedItems(d.items || []);
            if (this.researchFeedMoreBtn) this.researchFeedMoreBtn.disabled = !d.hasMore;
        } catch (e) {
            if (loadToken !== this.researchFeedLoadToken) return;
            this.researchFeedList.innerHTML = '';
            if (this.researchFeedHint) {
                this.researchFeedHint.textContent = '缓存读取失败，请点击获取最新。';
            }
        }
    }

    async fetchResearchFeedStart() {
        if (!this.researchFeedFetchBtn || !this.researchFeedList) return;
        this.researchFeedLoadToken++;
        this.researchFeedFetchBtn.disabled = true;
        if (this.researchFeedMoreBtn) this.researchFeedMoreBtn.disabled = true;
        this.researchFeedList.innerHTML = '<li class="research-feed-item">正在请求 arXiv / GitHub...</li>';
        this.researchFeedAllItems = [];
        this.researchFeedSelectedItems = [];
        this.researchFeedSelectedUrls.clear();
        this.updateImportBtnCount();
        try {
            const res = await fetch(`${this.apiBaseUrl}/research-feed/start`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
                body: '{}',
            });
            const json = await res.json();
            if (json.code !== 200 || !json.data) {
                this.researchFeedList.innerHTML = `<li class="research-feed-item">${this.escapeHtml(json.message || '加载失败')}</li>`;
                return;
            }
            const d = json.data;
            this.researchFeedSessionId = d.sessionId || null;
            this.applyResearchFeedMeta(d);
            this.renderResearchFeedItems(d.items || []);
            if (this.researchFeedMoreBtn) this.researchFeedMoreBtn.disabled = !d.hasMore;
        } catch (e) {
            this.researchFeedList.innerHTML = `<li class="research-feed-item">${this.escapeHtml(e.message || String(e))}</li>`;
        } finally {
            this.researchFeedFetchBtn.disabled = false;
        }
    }

    async fetchResearchFeedMore() {
        if (!this.researchFeedSessionId) return;
        if (!this.researchFeedMoreBtn) return;
        this.researchFeedMoreBtn.disabled = true;
        this.researchFeedFetchBtn.disabled = true;
        try {
            const res = await fetch(`${this.apiBaseUrl}/research-feed/more`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
                body: JSON.stringify({ sessionId: this.researchFeedSessionId }),
            });
            const json = await res.json();
            if (json.code !== 200 || !json.data) {
                this.showNotification(json.message || '加载失败', 'warning');
                return;
            }
            const d = json.data;
            this.applyResearchFeedMeta(d);
            const batch = d.items || [];
            if (batch.length === 0) {
                this.showNotification(d.message || '没有更多未展示条目', 'info');
            } else {
                this.renderResearchFeedItems(batch);
            }
            if (this.researchFeedMoreBtn) this.researchFeedMoreBtn.disabled = !d.hasMore;
        } catch (e) {
            this.showNotification(e.message || String(e), 'warning');
        } finally {
            if (this.researchFeedFetchBtn) this.researchFeedFetchBtn.disabled = false;
            if (this.researchFeedMoreBtn) this.researchFeedMoreBtn.disabled = false;
        }
    }

    applyResearchFeedMeta(d) {
        if (!this.researchFeedHint || !d) return;
        const ws = d.weekStart ? d.weekStart.substring(0, 10) : '';
        const we = d.weekEnd ? d.weekEnd.substring(0, 10) : '';
        const rem = d.remaining || 0;
        const prefix = d.cached ? '已加载缓存' : '时间窗口';
        this.researchFeedHint.textContent = `${prefix}：${ws} ~ ${we} · 池中未展示：${rem} 条`;
    }

    renderResearchFeedItems(items) {
        if (!this.researchFeedList) return;
        this.researchFeedAllItems = (this.researchFeedAllItems || []).concat(items);
        this.applyResearchFeedFilter();
    }

    applyResearchFeedFilter() {
        if (!this.researchFeedList) return;
        const source = this.researchFeedFilterSource || 'all';
        this.researchFeedFilteredItems = (this.researchFeedAllItems || []).filter(it =>
            source === 'all' || it.source === source
        );
        const items = this.researchFeedFilteredItems;
        const html = items.map((it, idx) => {
            const title = this.escapeHtml(it.title || '');
            const src = this.escapeHtml(it.source || '');
            const sum = this.escapeHtml(it.summary || '');
            const href = this.escapeHtml(it.url || '#');
            const dataUrl = this.escapeHtml(it.url || '');
            const pub = it.publishedAt ? it.publishedAt.substring(0, 10) : '';
            const sourceClass = src === 'arXiv' ? 'source-arxiv' : 'source-github';
            const checked = this.researchFeedSelectedUrls.has(it.url) ? 'checked' : '';
            return `<li class="research-feed-item" data-source="${src}">
                <label class="research-feed-checkbox">
                    <input type="checkbox" data-index="${idx}" data-url="${dataUrl}" ${checked} onchange="window._rfCheckChange(event)">
                </label>
                <div class="research-feed-item-content">
                    <p class="research-feed-item-meta"><span class="research-feed-source-tag ${sourceClass}">${src}</span> · ${pub}</p>
                    <h4 class="research-feed-item-title"><a href="${href}" target="_blank" rel="noopener noreferrer">${title}</a></h4>
                    <p class="research-feed-item-summary">${sum}</p>
                </div>
            </li>`;
        }).join('');
        this.researchFeedList.innerHTML = html || '<li class="research-feed-item">暂无条目</li>';
    }

    resetFilterButtons() {
        const container = document.getElementById('researchFeedFilter');
        if (!container) return;
        container.querySelectorAll('.research-feed-filter-btn').forEach(b => {
            b.classList.toggle('active', b.dataset.source === 'all');
        });
    }

    updateImportBtnCount() {
        if (this.researchFeedImportBtn) {
            const n = (this.researchFeedSelectedItems || []).length;
            this.researchFeedImportBtn.textContent = `导入到会话 (${n})`;
            this.researchFeedImportBtn.disabled = n === 0;
        }
    }

    getResearchFeedItemForCheckbox(cb) {
        if (!cb) return null;
        const url = cb.getAttribute('data-url');
        if (url) {
            const byUrl = (this.researchFeedAllItems || []).find(it => it.url === url);
            if (byUrl) return byUrl;
        }
        const idx = parseInt(cb.getAttribute('data-index'), 10);
        if (!isNaN(idx) && this.researchFeedFilteredItems && this.researchFeedFilteredItems[idx]) {
            return this.researchFeedFilteredItems[idx];
        }
        return null;
    }

    syncVisibleResearchFeedSelections() {
        if (!this.researchFeedList) return;
        const checkboxes = this.researchFeedList.querySelectorAll('input[type="checkbox"]');
        checkboxes.forEach(cb => {
            const item = this.getResearchFeedItemForCheckbox(cb);
            if (!item || !item.url) return;
            if (cb.checked) {
                this.researchFeedSelectedUrls.add(item.url);
            } else {
                this.researchFeedSelectedUrls.delete(item.url);
            }
        });
    }

    refreshResearchFeedSelectedItems() {
        this.researchFeedSelectedItems = (this.researchFeedAllItems || [])
            .filter(it => it.url && this.researchFeedSelectedUrls.has(it.url));
        this.updateImportBtnCount();
    }

    handleCheckboxChange(event) {
        if (!this.researchFeedList) return;
        if (event && event.target && event.target.type === 'checkbox') {
            const item = this.getResearchFeedItemForCheckbox(event.target);
            if (item && item.url) {
                if (event.target.checked) {
                    this.researchFeedSelectedUrls.add(item.url);
                } else {
                    this.researchFeedSelectedUrls.delete(item.url);
                }
            }
        } else {
            this.syncVisibleResearchFeedSelections();
        }
        this.refreshResearchFeedSelectedItems();
    }

    showConvPicker() {
        if (!this.researchFeedConvPicker) return;
        this.syncVisibleResearchFeedSelections();
        this.refreshResearchFeedSelectedItems();
        if (this.researchFeedSelectedItems.length === 0) {
            this.showNotification('请先勾选要导入的文献', 'warning');
            return;
        }
        // 填充会话列表
        if (this.researchFeedConvSelect) {
            this.researchFeedConvSelect.innerHTML = '<option value="">-- 新建会话 --</option>';
            (this.chatHistories || []).forEach(conv => {
                const opt = document.createElement('option');
                opt.value = conv.conversationId;
                opt.textContent = conv.title || conv.conversationId;
                this.researchFeedConvSelect.appendChild(opt);
            });
        }
        this.researchFeedConvPicker.style.display = 'flex';
    }

    hideConvPicker() {
        if (this.researchFeedConvPicker) {
            this.researchFeedConvPicker.style.display = 'none';
        }
    }

    async confirmImport() {
        this.syncVisibleResearchFeedSelections();
        this.refreshResearchFeedSelectedItems();
        if (this.researchFeedSelectedItems.length === 0) {
            this.showNotification('请先勾选要导入的文献', 'warning');
            return;
        }
        const conversationId = this.researchFeedConvSelect ? this.researchFeedConvSelect.value : '';
        try {
            const res = await fetch(`${this.apiBaseUrl}/research-feed/import`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
                body: JSON.stringify({
                    items: this.researchFeedSelectedItems,
                    conversationId: conversationId || null,
                    userId: this.currentUserId
                }),
            });
            const json = await res.json();
            if (json.code === 200 && json.data) {
                const d = json.data;
                this.showNotification(`成功导入 ${d.importedCount} 篇文献到会话`, 'success');
                this.hideConvPicker();
                this.researchFeedSelectedItems = [];
                this.researchFeedSelectedUrls.clear();
                this.updateImportBtnCount();
                // 刷新会话列表
                this.loadChatHistories();
                // 取消所有勾选
                if (this.researchFeedList) {
                    this.researchFeedList.querySelectorAll('input[type="checkbox"]').forEach(cb => cb.checked = false);
                }
            } else {
                this.showNotification(json.message || '导入失败', 'warning');
            }
        } catch (e) {
            this.showNotification(e.message || '导入失败', 'warning');
        }
    }
}

// 添加CSS动画
const style = document.createElement('style');
style.textContent = `
    @keyframes slideIn {
        from {
            transform: translateX(100%);
            opacity: 0;
        }
        to {
            transform: translateX(0);
            opacity: 1;
        }
    }
    
    @keyframes slideOut {
        from {
            transform: translateX(0);
            opacity: 1;
        }
        to {
            transform: translateX(100%);
            opacity: 0;
        }
    }
`;
document.head.appendChild(style);

// 兼容已渲染的旧 checkbox inline onchange，同时配合列表级事件委托。
window._rfCheckChange = function(event) {
    const app = window._knowopsApp;
    if (app) app.handleCheckboxChange(event);
};

// 初始化应用
document.addEventListener('DOMContentLoaded', () => {
    window._knowopsApp = new KnowOpsAgentApp();
});
